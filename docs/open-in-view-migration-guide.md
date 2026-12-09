# open-in-view=false 전환 가이드

## 1. 배경

`devine-api`는 `spring.jpa.open-in-view` 설정이 없어 Spring Boot 기본값인 `true`가 적용되어 있었다.
OSIV(Open Session In View)=true이면 영속성 컨텍스트(EntityManager)가 HTTP 요청이 끝날 때까지 열려 있다. Hibernate 커넥션 처리 방식에 따라서는 한 번 잡은 DB 커넥션도 그때까지 반납되지 않을 수 있어, 외부 API 호출이 섞인 요청이 몰리면 HikariCP 커넥션 풀이 고갈될 위험이 있다.

#357에서 `devine-api`도 `open-in-view: false`로 전환했다. 이 문서는 전환 시 확인한 내용과, 이후 코드를 작성할 때 지켜야 할 규칙을 정리한다.

참고: `devine-realtime`은 이미 `open-in-view: false`가 적용되어 있다.

---

## 2. OSIV가 뭔지

OSIV=true이면 Spring Boot가 등록한 `OpenEntityManagerInViewInterceptor`가 요청 처리 시작 시 영속성 컨텍스트(PC)를 열고, 요청 처리가 끝날 때 닫는다. ArgumentResolver, Controller, Service가 모두 같은 PC를 공유한다.

```
OSIV=true
─────────────────────────────────────────────────────
[Interceptor] PC 오픈
  → ArgumentResolver          ← 이 PC에서 조회 → MANAGED
  → Controller
  → @Transactional Service    ← 기존 PC에 합류
  → Controller (응답 직렬화)  ← 여기서도 LAZY 로드 가능
[Interceptor] PC 닫기
─────────────────────────────────────────────────────

OSIV=false
─────────────────────────────────────────────────────
[Interceptor 없음]
  → ArgumentResolver          ← 조회용 PC가 바로 닫힘 → DETACHED
  → Controller
  → @Transactional Service    ← 트랜잭션마다 새 PC, 트랜잭션 종료 시 닫힘
  → Controller (응답 직렬화)  ← PC 없음, LAZY 로드 불가
─────────────────────────────────────────────────────
```

OSIV가 직접 정하는 것은 **PC(EntityManager)의 수명**이다. 물리 DB 커넥션을 언제 잡고 언제 반납하는지는 Hibernate 커넥션 처리 방식(connection handling mode)에도 달려 있다. 따라서 전환 효과는 배포 후 `hikaricp.connections.active` 지표로 확인한다.

- [Spring `OpenEntityManagerInViewInterceptor`](https://docs.spring.io/spring-framework/docs/6.2.10/javadoc-api/org/springframework/orm/jpa/support/OpenEntityManagerInViewInterceptor.html)
- [Hibernate Database connection handling](https://docs.hibernate.org/stable/orm/userguide/html_single/#database-connection-handling)

---

## 3. CurrentMemberArgumentResolver 문제

이 프로젝트에서 OSIV 전환 시 가장 주의해야 할 지점은 `CurrentMemberArgumentResolver`다.

```java
// CurrentMemberArgumentResolver.java
@Override
public Object resolveArgument(...) {
    // 이 시점에 트랜잭션이 없다.
    // Spring Data가 쿼리용 트랜잭션을 잠깐 열었다가 즉시 닫는다.
    return memberRepository.findByClerkId(clerkPrincipal.getClerkId())
            .orElseThrow(() -> new AuthException(AuthErrorReason.NOT_REGISTERED));
}
// → 반환된 Member 엔티티는 이 시점부터 DETACHED 상태
```

OSIV=true일 때는 ArgumentResolver와 Service가 같은 영속성 컨텍스트를 공유하므로 Member가 MANAGED 상태를 유지했다.
OSIV=false로 바꾸면 @Transactional Service 메서드가 시작될 때 새 영속성 컨텍스트가 만들어지고, 여기에 Member는 속해 있지 않아 DETACHED 상태가 된다.

**DETACHED 엔티티의 문제점:**
- setter 호출해도 dirty tracking이 동작하지 않아 변경사항이 DB에 반영되지 않음
- LAZY 컬렉션 접근 시 `LazyInitializationException` 발생

---

## 4. 영향 범위 (#357 기준)

### 수정한 곳

`@CurrentMember`로 받은 DETACHED 회원을 직접 수정하던 2곳. OSIV=false에서 재현 테스트로 실패를 확인한 뒤 수정했다.

| 메서드 | OSIV=false에서 수정 전 증상 |
|--------|------|
| `MemberCommandServiceImpl.updateMember()` (`PATCH /api/v1/members/me`) | `domains`를 보내 카테고리를 바꾸면 `member.clearCategories()`에서 `LazyInitializationException` → 500. `domains` 없이 닉네임 등만 바꾸면 200 응답 후에도 DB 값은 그대로 |
| `MemberCommandServiceImpl.syncGitHubRepositories()` (`POST /api/v1/members/me/git-repos`) | 기존 `githubUsername`이 비어 있으면 200 응답 후에도 DB 값은 null (`member.updateGithubUsername()` 미반영) |

### 확인했고 수정이 필요 없는 곳

| 대상 | 이유 |
|------|------|
| `MemberCommandServiceImpl.withdraw()` | `memberRepository.save(member)`가 DETACHED 엔티티를 merge로 반영 |
| `MemberCommandServiceImpl.syncGithubLinkStatus()` | 회원 엔티티 대신 ID 기반 UPDATE(`memberRepository.updateGithubUsername(id, ...)`)로 반영 |
| `MemberWithdrawalCommandServiceImpl.withdraw()` | 진입 시 회원을 락으로 재조회 |
| `MatchingCommandServiceImpl.applyToProject()` 등 | 진입 시 `lockActiveMember(current.getId())`로 재조회 |
| `MemberQueryServiceImpl.findContributionsByNickname()` | 대상 회원을 서비스 안에서 직접 조회 (#376에서 ID 기반 UPDATE로 변경) |
| 작성자/권한 비교 | 전부 `getId().equals(...)` ID 비교라 인스턴스가 달라도 무관 |
| Controller | 모두 DTO 반환, 엔티티를 직접 직렬화하지 않음 |
| `@Async` 이벤트 리스너 | 원래 별도 스레드라 OSIV 범위 밖 |
| `ReportSyncCommandServiceImpl`, `PaymentCommandServiceImpl` | `TransactionTemplate`으로 트랜잭션 경계를 명시적으로 관리 |
| `Member`로 향하는 cascade | 없음. DETACHED 회원을 FK 참조로 넣어 저장해도 안전 |

`devine-realtime`은 처음부터 `open-in-view: false`였다. `ChatController`는 `member.getId()`만 넘기고, SSE/WebSocket 인증은 `JdbcTemplate`으로 `memberId`만 조회한다.

### 외부 API 호출을 트랜잭션 밖으로 옮긴 곳 (#376)

OSIV를 꺼도 `@Transactional` 메서드 안에서 외부 API를 호출하면 응답을 기다리는 동안 DB 커넥션을 잡고 있다(5장 참고). 아래 메서드는 외부 호출을 트랜잭션 밖으로 옮겼다.

| 메서드 | 변경 |
|--------|------|
| `MemberCommandServiceImpl.syncGitHubRepositories()` | `SUPPORTS`로 바꿔 Clerk·GitHub 호출을 트랜잭션 밖에서 실행. 레포 upsert와 페이지 조회만 `TransactionTemplate`의 짧은 트랜잭션에서 처리. username은 회원 재조회 대신 조회 직후 `memberRepository.updateGithubUsername(id, ...)`로 저장하므로 레포 저장이 실패해도 남음 |
| `MemberQueryServiceImpl.findContributionsByNickname()` | `SUPPORTS`로 변경. username은 dirty checking 대신 `memberRepository.updateGithubUsername(id, ...)`로 저장 |
| `MemberQueryServiceImpl.findMyContributions()` | DB를 쓰지 않으므로 `SUPPORTS`로 변경 |
| `GitHubApiClient`의 GraphQL 호출(`getContributedRepositories()`, `getContributions()`) | read timeout이 있는 `externalApiRestClient` 사용 |

---

## 5. 작성 규칙

`@CurrentMember`로 받은 `Member`는 **항상 DETACHED**라고 가정한다.

- ID, 닉네임 같은 **단순 필드 읽기**, **쿼리 파라미터나 FK 참조**로 쓰는 것은 그대로 써도 된다.
- **필드를 수정**하거나 **LAZY 연관관계(`memberCategories` 등)에 접근**해야 하면 서비스 진입 시 재조회한다.

```java
@Override
public MemberResDTO.MemberProfileDTO updateMember(Member currentMember, MemberReqDTO.UpdateMemberDTO dto) {
    Member member = findManagedMember(currentMember);  // 현재 트랜잭션의 영속성 컨텍스트에서 재조회

    member.updateNickname(dto.nickname());  // MANAGED → dirty checking 동작
    member.clearCategories();               // LAZY 컬렉션 접근 가능
    // ...
}
```

- 동시 수정이 걱정되는 단일 컬럼 변경은 `syncGithubLinkStatus()`처럼 ID 기반 UPDATE 쿼리를 써도 된다.
- 엔티티 → DTO 변환은 트랜잭션 안(서비스)에서 끝낸다. 트랜잭션 밖(Controller, `@Async` 리스너)에서 LAZY 필드를 읽으려면 fetch join으로 미리 로딩한다.
- `@CurrentMember` 회원을 수정하는 API를 새로 만들 때는 6장의 방식으로 DB 반영 여부를 확인하는 테스트를 함께 작성한다. 이 규칙들은 문서로만 강제되므로, 재조회를 빠뜨려도 컴파일이나 기존 테스트로는 잡히지 않는다.

> `@CurrentMember`가 엔티티 대신 `id`·`status` 등의 값 객체를 반환하도록 바꿔, DETACHED 엔티티가 서비스로 넘어가지 않게 하는 방안은 #389에서 논의한다.

### 외부 API 호출은 트랜잭션 밖에서

`hibernate.connection.provider_disables_autocommit` 설정이 없어 트랜잭션은 시작 시점에 DB 커넥션을 확보하고 끝날 때까지 반납하지 않는다. 읽기 전용 트랜잭션도 마찬가지다. 그래서 `@Transactional` 메서드 안에서 외부 API(Clerk, GitHub 등)를 호출하면 응답을 기다리는 동안 커넥션을 점유한다.

- 외부 API를 호출하는 서비스 메서드는 **외부 호출 → 짧은 트랜잭션에서 DB 쓰기** 순서로 나눈다.
- 클래스 레벨 `@Transactional`이 있으면 메서드에 `@Transactional(propagation = Propagation.SUPPORTS)`를 붙여 트랜잭션 없이 실행되게 한다.
- DB 작업이 레포지토리 메서드 하나면 그 메서드의 트랜잭션으로 충분하다. 여러 쿼리를 한 트랜잭션으로 묶거나 dirty checking이 필요하면 `TransactionTemplate`을 쓴다. 같은 클래스의 메서드를 내부 호출하면 프록시를 거치지 않아 `@Transactional`이 적용되지 않는다.
- 트랜잭션 없이 조회한 엔티티는 DETACHED다. 수정은 ID 기반 UPDATE 쿼리로 하거나 `TransactionTemplate` 안에서 다시 조회한 뒤 한다.
- 외부 호출에는 read timeout이 있는 `externalApiRestClient`를 쓴다.

```java
@Override
@Transactional(propagation = Propagation.SUPPORTS)
public PagedResponse<MemberResDTO.GitRepoDTO> syncGitHubRepositories(Member member, MemberReqDTO.GitRepoSyncDTO dto) {
    List<GitHubRepositoryDTO> githubRepos = gitHubService.getContributedRepositories(member.getClerkId());  // 트랜잭션 밖

    return transactionTemplate.execute(status -> saveGitRepos(member, githubRepos, dto));  // 짧은 트랜잭션
}
```

---

## 6. 테스트 시 주의

`IntegrationTestSupport`의 클래스 레벨 `@Transactional`을 그대로 쓰는 MockMvc 테스트에서는 요청 전체가 하나의 테스트 트랜잭션에 포함된다.
이 안에서는 `@CurrentMember` 회원도 MANAGED 상태라, DETACHED 회원을 수정해서 생기는 결함이 드러나지 않는다.

DETACHED 회원 처리를 검증하려면 `OsivDisabledMemberFlowTest`나 `MemberGithubLinkStatusCommitTest`처럼 테스트 트랜잭션을 끄고(`@Transactional(propagation = Propagation.NOT_SUPPORTED)`) 실제 요청과 같은 트랜잭션 경계로 실행한 뒤, DB에서 다시 조회해 반영 여부를 확인한다. 이 경우 테스트 데이터는 직접 정리해야 한다.

외부 API가 트랜잭션 밖에서 호출되는지도 같은 방식으로 검증한다. 테스트 트랜잭션이 켜져 있으면 `SUPPORTS` 메서드가 그 트랜잭션에 합류해 항상 트랜잭션 안으로 보인다. 테스트 트랜잭션을 끈 상태에서 외부 클라이언트 mock의 응답 시점에 `TransactionSynchronizationManager.isActualTransactionActive()`가 `false`인지 확인한다.

---

## 7. 배포 후 확인

1. 앱 기동 로그에서 `spring.jpa.open-in-view is enabled by default` 경고 메시지가 사라졌는지 확인
2. 프로필 수정, GitHub 레포 동기화, GitHub 연결 상태 조회, 회원 탈퇴 흐름 스모크 테스트
   - 이번 결함은 "200 응답인데 DB 미반영" 형태라 응답 코드만으로는 놓칠 수 있다. 수정 요청 뒤 GET으로 다시 조회해 반영 여부까지 확인한다.
3. 머지 후 며칠간 dev 로그에서 `LazyInitializationException` 발생 여부 확인
   - 코드 검토로 수정이 필요 없다고 판단한 경로(4장)는 스모크 테스트 대상에 없으므로 로그로 확인한다.
