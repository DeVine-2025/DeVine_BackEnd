package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.category.converter.CategoryConverter;
import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.entity.mapping.MemberCategory;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.image.entity.Image;
import com.umc.devine.domain.image.enums.ImageType;
import com.umc.devine.domain.image.exception.ImageException;
import com.umc.devine.domain.image.exception.code.ImageErrorReason;
import com.umc.devine.domain.image.repository.ImageRepository;
import com.umc.devine.domain.member.converter.MemberConverter;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Contact;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.entity.MemberAgreement;
import com.umc.devine.domain.member.entity.Terms;
import com.umc.devine.domain.member.enums.ContactType;
import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.member.exception.MemberException;
import com.umc.devine.domain.member.exception.code.MemberErrorReason;
import com.umc.devine.domain.member.repository.ContactRepository;
import com.umc.devine.domain.member.repository.GitRepoUrlRepository;
import com.umc.devine.domain.member.repository.MemberAgreementRepository;
import com.umc.devine.domain.member.helper.EmailHasher;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.repository.MemberRestrictionRepository;
import com.umc.devine.domain.member.repository.TermsRepository;
import com.umc.devine.domain.techstack.converter.TechstackConverter;
import com.umc.devine.domain.techstack.dto.TechstackResDTO;
import com.umc.devine.domain.techstack.entity.Techstack;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechstackSource;
import com.umc.devine.domain.techstack.exception.TechstackException;
import com.umc.devine.domain.techstack.exception.code.TechstackErrorReason;
import com.umc.devine.domain.techstack.repository.DevTechstackRepository;
import com.umc.devine.domain.techstack.repository.TechstackRepository;
import com.umc.devine.global.dto.PagedResponse;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubApiClient;
import com.umc.devine.infrastructure.github.GitHubService;
import com.umc.devine.infrastructure.github.dto.GitHubRepositoryDTO;
import com.umc.devine.domain.report.repository.DevReportRepository;
import com.umc.devine.domain.ticket.service.command.ReportCreditCommandService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class MemberCommandServiceImpl implements MemberCommandService {

    private final MemberRepository memberRepository;
    private final MemberCategoryRepository memberCategoryRepository;
    private final CategoryRepository categoryRepository;
    private final ContactRepository contactRepository;
    private final TechstackRepository techstackRepository;
    private final DevTechstackRepository devTechstackRepository;
    private final ImageRepository imageRepository;
    private final TermsRepository termsRepository;
    private final MemberAgreementRepository memberAgreementRepository;
    private final GitRepoUrlRepository gitRepoUrlRepository;
    private final GitHubService gitHubService;
    private final GitHubApiClient gitHubApiClient;
    private final ClerkApiClient clerkApiClient;
    private final DevReportRepository devReportRepository;
    private final EntityManager entityManager;
    private final ReportCreditCommandService reportCreditCommandService;
    private final EmailHasher emailHasher;
    private final MemberRestrictionRepository memberRestrictionRepository;
    private final TransactionTemplate transactionTemplate;

    @Override
    public MemberResDTO.SignupResultDTO signup(ClerkPrincipal principal, MemberReqDTO.SignupDTO dto) {
        // 1. 이미 가입된 회원인지 확인
        if (memberRepository.existsByClerkId(principal.getClerkId())) {
            throw new MemberException(MemberErrorReason.ALREADY_REGISTERED);
        }

        emailHasher.hash(principal.getEmail())
                .filter(hash -> memberRestrictionRepository.existsByEmailHashAndExpiresAtAfter(hash, LocalDateTime.now()))
                .ifPresent(hash -> {
                    throw new MemberException(MemberErrorReason.RESTRICTED_FROM_SIGNUP);
                });

        // 2. 프로필 이미지 검증 (선택사항)
        validateProfileImage(dto.imageUrl());

        // 3. 약관 검증 및 필수 약관 동의 확인
        List<Terms> allTerms = termsRepository.findAll();
        List<Terms> requiredTerms = allTerms.stream()
                .filter(Terms::getRequired)
                .toList();

        for (Terms required : requiredTerms) {
            boolean agreed = dto.agreements().stream()
                    .filter(a -> a.termsId().equals(required.getId()))
                    .findFirst()
                    .map(MemberReqDTO.AgreementDTO::agreed)
                    .orElse(false);

            if (!agreed) {
                throw new MemberException(MemberErrorReason.REQUIRED_TERMS_NOT_AGREED);
            }
        }

        // 4. 관심 도메인 검증
        List<Category> categories = categoryRepository.findAllById(dto.categoryIds());
        if (categories.size() != dto.categoryIds().size()) {
            throw new MemberException(MemberErrorReason.CATEGORY_NOT_FOUND);
        }

        // 5. 기술 스택 검증 (선택사항)
        List<Techstack> techstacks = new ArrayList<>();
        if (dto.techstackIds() != null && !dto.techstackIds().isEmpty()) {
            techstacks = techstackRepository.findAllById(dto.techstackIds());
            if (techstacks.size() != dto.techstackIds().size()) {
                throw new MemberException(MemberErrorReason.TECHSTACK_NOT_FOUND);
            }
        }

        // 6. Member 생성 및 저장
        Member member = MemberConverter.toMember(dto, principal);
        memberRepository.save(member);

        // 7. 약관 동의 저장
        List<MemberAgreement> agreements = MemberConverter.toMemberAgreements(member, allTerms, dto.agreements());
        memberAgreementRepository.saveAll(agreements);

        // 8. 관심 도메인 저장
        List<MemberCategory> memberCategories = MemberConverter.toMemberCategories(member, categories);
        memberCategoryRepository.saveAll(memberCategories);

        // 9. 기술 스택 저장 (선택사항)
        if (!techstacks.isEmpty()) {
            List<DevTechstack> devTechstacks = MemberConverter.toDevTechstacks(member, techstacks);
            devTechstackRepository.saveAll(devTechstacks);
        }

        // 10. 연락처 저장 (선택사항)
        List<Contact> contacts = new ArrayList<>();
        if (principal.getEmail() != null) {
            contacts.add(MemberConverter.toSignupContact(member, ContactType.EMAIL, principal.getEmail()));
        }
        if (dto.linkedin() != null && !dto.linkedin().isBlank()) {
            contacts.add(MemberConverter.toSignupContact(member, ContactType.LINKEDIN, dto.linkedin()));
        }
        if (!contacts.isEmpty()) {
            contactRepository.saveAll(contacts);
        }

        // 11. 초기 리포트 생성권 지급
        reportCreditCommandService.initializeCredit(member);

        return MemberConverter.toSignupResultDTO(member);
    }

    @Override
    public MemberResDTO.MemberProfileDTO updateMember(Member currentMember, MemberReqDTO.UpdateMemberDTO dto) {
        Member member = findManagedMember(currentMember);

        // 닉네임 중복 검증
        if (dto.nickname() != null && !dto.nickname().equals(member.getNickname())) {
            if (memberRepository.existsByNickname(dto.nickname())) {
                throw new MemberException(MemberErrorReason.NICKNAME_DUPLICATED);
            }
        }

        // 프로필 이미지 검증
        validateProfileImage(dto.imageUrl());

        // 멤버 업데이트
        java.util.Optional.ofNullable(dto.nickname()).ifPresent(member::updateNickname);
        java.util.Optional.ofNullable(dto.imageUrl()).ifPresent(member::updateImage);
        java.util.Optional.ofNullable(dto.address()).ifPresent(member::updateAddress);
        java.util.Optional.ofNullable(dto.body()).ifPresent(member::updateBody);
        java.util.Optional.ofNullable(dto.mainType()).ifPresent(member::updateMainType);
        java.util.Optional.ofNullable(dto.disclosure()).ifPresent(member::updateDisclosure);
        java.util.Optional.ofNullable(dto.proposalAlarm()).ifPresent(member::updateProposalAlarm);

        // 카테고리 업데이트 (orphanRemoval + flush로 DELETE 후 INSERT 보장)
        if (dto.domains() != null) {
            if (dto.domains().length == 0) {
                throw new MemberException(MemberErrorReason.CATEGORY_REQUIRED);
            }
            List<Category> categories = categoryRepository.findAllByGenreIn(Arrays.asList(dto.domains()));
            if (categories.size() != dto.domains().length) {
                throw new MemberException(MemberErrorReason.CATEGORY_NOT_FOUND);
            }
            member.clearCategories();
            entityManager.flush();  // DELETE 먼저 실행
            member.addCategories(categories);
        }

        // 연락처 업데이트 (null이면 유지, 빈 배열이면 전체 삭제)
        if (dto.contacts() != null) {
            contactRepository.deleteAllByMember(member);
            if (dto.contacts().length > 0) {
                contactRepository.saveAll(MemberConverter.toContacts(member, dto.contacts()));
            }
        }

        return MemberConverter.toOwnerProfileDTO(
                member,
                memberCategoryRepository.findAllByMemberWithCategory(member),
                contactRepository.findAllByMember(member)
        );
    }

    @Override
    public TechstackResDTO.DevTechstackListDTO addMemberTechstacks(Member member, MemberReqDTO.AddTechstackDTO dto) {
        List<Techstack> techstacks = techstackRepository.findAllById(Arrays.asList(dto.techstackIds()));

        if (techstacks.size() != dto.techstackIds().length) {
            throw new TechstackException(TechstackErrorReason.NOT_FOUND);
        }

        List<DevTechstack> existingTechstacks = devTechstackRepository.findAllByMemberAndTechstackIn(member, techstacks);
        if (!existingTechstacks.isEmpty()) {
            throw new MemberException(MemberErrorReason.TECHSTACK_ALREADY_EXISTS);
        }

        devTechstackRepository.saveAll(
                TechstackConverter.toDevTechstacks(member, techstacks, TechstackSource.MANUAL)
        );

        return TechstackConverter.toDevTechstackListDTO(devTechstackRepository.findAllByMemberWithTechstack(member));
    }

    @Override
    public TechstackResDTO.DevTechstackListDTO removeMemberTechstacks(Member member, MemberReqDTO.RemoveTechstackDTO dto) {
        List<Techstack> techstacks = techstackRepository.findAllById(Arrays.asList(dto.techstackIds()));

        if (techstacks.size() != dto.techstackIds().length) {
            throw new TechstackException(TechstackErrorReason.NOT_FOUND);
        }

        List<DevTechstack> targetTechstacks = devTechstackRepository.findAllByMemberAndTechstackInWithTechstack(member, techstacks);

        List<DevTechstack> deletedTechstacks = targetTechstacks.stream()
                .filter(dt -> dto.source() == null || dt.getSource() == dto.source())
                .toList();

        devTechstackRepository.deleteAll(deletedTechstacks);

        return TechstackConverter.toDevTechstackListDTO(deletedTechstacks);
    }

    // 탈퇴 기능을 위한 장치
    @Override
    public void withdraw(Member member) {
        // 테스트 코드 등에서 회원의 상태를 DELETED로 변경하여 조회 필터링을 검증하기 위해 사용됩니다.
        member.withdraw();
        memberRepository.save(member);
    }

    /**
     * 외부 API(Clerk, GitHub) 호출은 트랜잭션 밖에서 하고, username 갱신만 짧은 트랜잭션의 컬럼 단위 쿼리로 처리한다.
     * SUPPORTS라 컨트롤러에서 호출되면 트랜잭션 없이 실행되고, 갱신 쿼리는 레포지토리 메서드의 트랜잭션에서 실행된다.
     * 엔티티를 수정하지 않으므로 dirty checking으로 다른 컬럼을 덮어쓰지 않는다.
     */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public MemberResDTO.GithubLinkStatusDTO syncGithubLinkStatus(Member member) {
        String savedUsername = member.getGithubUsername();

        // 연결 여부는 리포트 생성, 레포 동기화와 같은 기준(GitHub 토큰)으로 판단
        Optional<ClerkApiClient.GitHubToken> token = callClerk(() -> clerkApiClient.findGitHubToken(member.getClerkId()));

        if (token.isEmpty()) {
            if (savedUsername != null) {
                memberRepository.updateGithubUsername(member.getId(), null);
            }
            return MemberConverter.toGithubLinkStatusDTO(false, null);
        }

        // username은 토큰이 속한 GitHub 계정 기준. Clerk에 없으면 같은 토큰으로 GitHub /user 조회
        String githubUsername = callClerk(() -> clerkApiClient.findGitHubUsername(
                        member.getClerkId(), token.get().externalAccountId()))
                .orElseGet(() -> findGithubLogin(token.get().accessToken(), savedUsername));

        if (githubUsername != null && !githubUsername.equals(savedUsername)) {
            memberRepository.updateGithubUsername(member.getId(), githubUsername);
        }
        return MemberConverter.toGithubLinkStatusDTO(true, githubUsername);
    }

    // Clerk 호출 실패는 연결 안 됨과 구분해서 AUTH502_1로 응답
    private <T> T callClerk(Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalStateException e) {
            log.warn("[GitHub 연결 상태] Clerk API 호출 실패", e);
            throw new AuthException(AuthErrorReason.CLERK_API_ERROR);
        }
    }

    // Clerk 정보에 username이 없을 때 GitHub /user로 조회. 실패하면 저장된 값을 그대로 사용
    private String findGithubLogin(String accessToken, String savedUsername) {
        try {
            Map<String, Object> userInfo = gitHubApiClient.getUserInfo(accessToken);
            Object login = userInfo == null ? null : userInfo.get("login");
            if (login instanceof String value && !value.isBlank()) {
                return value;
            }
        } catch (AuthException e) {
            log.warn("[GitHub 연결 상태] GitHub 사용자 조회 실패", e);
        }
        return savedUsername;
    }

    /**
     * 외부 API(Clerk, GitHub) 호출은 트랜잭션 밖에서 끝내고, DB 쓰기와 페이지 조회만 짧은 트랜잭션에서 처리한다.
     * SUPPORTS라 컨트롤러에서 호출되면 트랜잭션 없이 실행되어 외부 API 응답을 기다리는 동안 DB 커넥션을 잡지 않는다.
     * 같은 클래스 내부 호출은 프록시를 거치지 않아 @Transactional이 적용되지 않으므로 TransactionTemplate을 쓴다.
     */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PagedResponse<MemberResDTO.GitRepoDTO> syncGitHubRepositories(Member member, MemberReqDTO.GitRepoSyncDTO dto) {
        // GitHub username이 없으면 조회해서 저장
        String newGithubUsername = member.getGithubUsername() == null
                ? (String) gitHubService.getUserInfo(member.getClerkId()).get("login")
                : null;

        List<GitHubRepositoryDTO> githubRepos = gitHubService.getContributedRepositories(member.getClerkId());

        return transactionTemplate.execute(status -> saveGitRepos(member, newGithubUsername, githubRepos, dto));
    }

    /**
     * 반드시 트랜잭션 안에서 호출한다. 기존 레포의 설명 갱신이 dirty checking에 의존한다.
     * member는 DETACHED 상태일 수 있어 쿼리 파라미터와 FK 참조로만 쓰고, username은 컬럼 단위 쿼리로 갱신해 다른 컬럼을 덮어쓰지 않는다.
     */
    private PagedResponse<MemberResDTO.GitRepoDTO> saveGitRepos(
            Member member,
            String newGithubUsername,
            List<GitHubRepositoryDTO> githubRepos,
            MemberReqDTO.GitRepoSyncDTO dto
    ) {
        if (newGithubUsername != null) {
            memberRepository.updateGithubUsername(member.getId(), newGithubUsername);
        }

        // 기존 레포를 한 번에 조회하여 Map으로 변환 (gitUrl -> GitRepoUrl)
        Map<String, GitRepoUrl> existingRepos = gitRepoUrlRepository.findAllByMember(member).stream()
                .collect(Collectors.toMap(GitRepoUrl::getGitUrl, Function.identity()));

        List<GitRepoUrl> newRepos = new ArrayList<>();

        for (GitHubRepositoryDTO repo : githubRepos) {
            GitRepoUrl existing = existingRepos.get(repo.getHtmlUrl());

            if (existing != null) {
                // 값이 같으면 dirty 표시 안됨 → UPDATE 쿼리 발생 안함
                existing.updateDescription(repo.getDescription());
            } else {
                GitRepoUrl newRepo = GitRepoUrl.builder()
                        .member(member)
                        .gitUrl(repo.getHtmlUrl())
                        .gitDescription(repo.getDescription())
                        .build();
                newRepos.add(newRepo);
            }
        }

        if (!newRepos.isEmpty()) {
            gitRepoUrlRepository.saveAll(newRepos);
        }

        // 페이지네이션된 결과 조회
        Page<GitRepoUrl> repoPage = gitRepoUrlRepository.findAllByMemberOrderByCreatedAtDesc(member, dto.toPageable());

        // 리포트 존재 여부 배치 조회
        List<Long> gitRepoIds = repoPage.getContent().stream()
                .map(GitRepoUrl::getId)
                .collect(Collectors.toList());
        Set<Long> repoIdsWithReport = gitRepoIds.isEmpty()
                ? Set.of()
                : new HashSet<>(devReportRepository.findActiveReportGitRepoIds(gitRepoIds));

        List<MemberResDTO.GitRepoDTO> repoDTOs = repoPage.getContent().stream()
                .map(repo -> MemberConverter.toGitRepoDTO(repo, repoIdsWithReport.contains(repo.getId())))
                .collect(Collectors.toList());

        return PagedResponse.of(repoPage, repoDTOs);
    }

    /**
     * @CurrentMember로 받은 회원은 트랜잭션 밖(ArgumentResolver)에서 조회돼 open-in-view=false 환경에서는 DETACHED 상태다.
     * 회원 필드를 수정하거나 LAZY 컬렉션에 접근하려면 현재 트랜잭션의 영속성 컨텍스트에서 다시 조회해야 한다.
     */
    private Member findManagedMember(Member currentMember) {
        return memberRepository.findById(currentMember.getId())
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));
    }

    private void validateProfileImage(String imageUrl) {
        if (imageUrl == null) return;

        Image image = imageRepository.findByImageUrl(imageUrl)
                .orElseThrow(() -> new ImageException(ImageErrorReason.IMAGE_NOT_FOUND));
        if (image.getImageType() != ImageType.PROFILE) {
            throw new ImageException(ImageErrorReason.IMAGE_TYPE_MISMATCH);
        }
        if (!image.isUploaded()) {
            throw new ImageException(ImageErrorReason.IMAGE_NOT_UPLOADED);
        }
    }
}
