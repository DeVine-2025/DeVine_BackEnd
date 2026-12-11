package com.umc.devine.domain.member.repository;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.entity.mapping.MemberCategory;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.techstack.entity.Techstack;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechName;
import com.umc.devine.domain.techstack.enums.TechstackSource;
import com.umc.devine.domain.techstack.repository.DevTechstackRepository;
import com.umc.devine.domain.techstack.repository.TechstackRepository;
import com.umc.devine.support.CoreIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MemberRepositoryTest extends CoreIntegrationTestSupport {

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private MemberCategoryRepository memberCategoryRepository;

    @Autowired
    private TechstackRepository techstackRepository;

    @Autowired
    private DevTechstackRepository devTechstackRepository;

    private Member testMember;
    private Category testCategory;
    private Techstack testTechstack;

    @BeforeEach
    void setUp() {
        testCategory = categoryRepository.findByGenre(CategoryGenre.HEALTHCARE).orElseThrow();

        testTechstack = techstackRepository.findByName(TechName.JAVA).orElseThrow();

        testMember = memberRepository.save(Member.builder()
                .clerkId("clerk_test_123")
                .name("테스트")
                .nickname("testuser")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }

    @Nested
    @DisplayName("findByNickname")
    class FindByNicknameTest {

        @Test
        @DisplayName("닉네임으로 활성 회원을 조회한다")
        void findByNickname_success() {
            // when
            Optional<Member> result = memberRepository.findByNickname("testuser");

            // then
            assertThat(result).isPresent();
            assertThat(result.get().getNickname()).isEqualTo("testuser");
        }

        @Test
        @DisplayName("탈퇴한 회원은 닉네임으로 조회되지 않는다")
        void findByNickname_deletedMember() {
            // given
            testMember.withdraw();
            memberRepository.save(testMember);

            // when
            Optional<Member> result = memberRepository.findByNickname("testuser");

            // then
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("존재하지 않는 닉네임은 빈 Optional을 반환한다")
        void findByNickname_notFound() {
            // when
            Optional<Member> result = memberRepository.findByNickname("nonexistent");

            // then
            assertThat(result).isEmpty();
        }
    }

    @Nested
    @DisplayName("existsByNicknameInAnyStatus")
    class ExistsByNicknameInAnyStatusTest {

        @Test
        @DisplayName("존재하는 닉네임이면 true를 반환한다")
        void existsByNicknameInAnyStatus_true() {
            // when
            boolean result = memberRepository.existsByNicknameInAnyStatus("testuser");

            // then
            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("존재하지 않는 닉네임이면 false를 반환한다")
        void existsByNicknameInAnyStatus_false() {
            // when
            boolean result = memberRepository.existsByNicknameInAnyStatus("nonexistent");

            // then
            assertThat(result).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = MemberStatus.class, names = {"INACTIVE", "SUSPENDED", "PENDING_WITHDRAWAL", "DELETED"})
        @DisplayName("ACTIVE가 아닌 회원이 쓰는 닉네임도 true를 반환한다")
        void existsByNicknameInAnyStatus_nonActive(MemberStatus status) {
            // given
            memberRepository.save(Member.builder()
                    .clerkId("clerk_non_active")
                    .name("비활성")
                    .nickname("nonactive")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(status)
                    .build());

            // when
            boolean result = memberRepository.existsByNicknameInAnyStatus("nonactive");

            // then
            assertThat(result).isTrue();
        }
    }

    @Nested
    @DisplayName("findByClerkId")
    class FindByClerkIdTest {

        @Test
        @DisplayName("ClerkId로 회원을 조회한다")
        void findByClerkId_success() {
            // when
            Optional<Member> result = memberRepository.findByClerkId("clerk_test_123");

            // then
            assertThat(result).isPresent();
            assertThat(result.get().getClerkId()).isEqualTo("clerk_test_123");
        }
    }

    @Nested
    @DisplayName("findDevelopersByFilters")
    class FindDevelopersByFiltersTest {

        @Test
        @DisplayName("필터 없이 모든 개발자를 조회한다")
        void findDevelopersByFilters_noFilter() {
            // when
            Page<Member> result = memberRepository.findDevelopersByFilters(null,
                    null,
                    null,
                    null,
                    PageRequest.of(0, 10)
            );

            // then
            assertThat(result.getContent()).isNotEmpty();
        }

        @Test
        @DisplayName("카테고리로 필터링하여 개발자를 조회한다")
        void findDevelopersByFilters_withCategory() {
            // given
            MemberCategory memberCategory = MemberCategory.builder()
                    .member(testMember)
                    .category(testCategory)
                    .build();
            memberCategoryRepository.save(memberCategory);

            // when
            Page<Member> result = memberRepository.findDevelopersByFilters(null,
                    List.of(CategoryGenre.HEALTHCARE),
                    null,
                    null,
                    PageRequest.of(0, 10)
            );

            // then
            assertThat(result.getContent()).hasSize(1);
            assertThat(result.getContent().get(0).getNickname()).isEqualTo("testuser");
        }

        @Test
        @DisplayName("기술 스택 이름으로 필터링하여 개발자를 조회한다")
        void findDevelopersByFilters_withTechstackName() {
            // given
            DevTechstack devTechstack = DevTechstack.builder()
                    .member(testMember)
                    .techstack(testTechstack)
                    .source(TechstackSource.MANUAL)
                    .build();
            devTechstackRepository.save(devTechstack);

            // when
            Page<Member> result = memberRepository.findDevelopersByFilters(null,
                    null,
                    List.of(TechName.JAVA),
                    null,
                    PageRequest.of(0, 10)
            );

            // then
            assertThat(result.getContent()).hasSize(1);
        }

        @Test
        @DisplayName("비공개 프로필은 조회되지 않는다")
        void findDevelopersByFilters_excludePrivate() {
            // given
            memberRepository.save(Member.builder()
                    .clerkId("clerk_private_123")
                    .name("비공개")
                    .nickname("privateuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(false)
                    .used(MemberStatus.ACTIVE)
                    .build());

            // when
            Page<Member> result = memberRepository.findDevelopersByFilters(null,
                    null,
                    null,
                    null,
                    PageRequest.of(0, 10)
            );

            // then
            assertThat(result.getContent())
                    .extracting(Member::getNickname)
                    .doesNotContain("privateuser");
        }
    }

    @Nested
    @DisplayName("existsByClerkIdInAnyStatus")
    class ExistsByClerkIdInAnyStatusTest {

        @Test
        @DisplayName("존재하는 ClerkId면 true를 반환한다")
        void existsByClerkIdInAnyStatus_true() {
            // when
            boolean result = memberRepository.existsByClerkIdInAnyStatus("clerk_test_123");

            // then
            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("존재하지 않는 ClerkId면 false를 반환한다")
        void existsByClerkIdInAnyStatus_false() {
            // when
            boolean result = memberRepository.existsByClerkIdInAnyStatus("nonexistent_clerk_id");

            // then
            assertThat(result).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = MemberStatus.class, names = {"INACTIVE", "SUSPENDED", "PENDING_WITHDRAWAL", "DELETED"})
        @DisplayName("ACTIVE가 아닌 회원의 ClerkId도 true를 반환한다 (강제탈퇴 확정으로 익명화 없이 DELETED가 된 회원 포함)")
        void existsByClerkIdInAnyStatus_nonActive(MemberStatus status) {
            // given
            memberRepository.save(Member.builder()
                    .clerkId("clerk_non_active")
                    .name("비활성")
                    .nickname("nonactive")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(status)
                    .build());

            // when
            boolean result = memberRepository.existsByClerkIdInAnyStatus("clerk_non_active");

            // then
            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("탈퇴로 익명화된 회원의 ClerkId는 false를 반환한다")
        void existsByClerkIdInAnyStatus_withdrawnMember() {
            // given
            testMember.anonymizeForWithdrawal();
            memberRepository.saveAndFlush(testMember);

            // when
            boolean result = memberRepository.existsByClerkIdInAnyStatus("clerk_test_123");

            // then
            assertThat(result).isFalse();
        }
    }

    @Nested
    @DisplayName("search (관리자 유저 검색)")
    class SearchTest {

        @Autowired
        private com.umc.devine.domain.member.repository.ContactRepository contactRepository;

        @BeforeEach
        void setUpContacts() {
            contactRepository.save(com.umc.devine.domain.member.entity.Contact.builder()
                    .contactType(com.umc.devine.domain.member.enums.ContactType.EMAIL)
                    .value("testuser@example.com")
                    .member(testMember)
                    .build());
        }

        private com.querydsl.core.BooleanBuilder keywordPredicate(String keyword) {
            com.umc.devine.domain.member.entity.QMember member = com.umc.devine.domain.member.entity.QMember.member;
            com.umc.devine.domain.member.entity.QContact contact = com.umc.devine.domain.member.entity.QContact.contact;

            com.querydsl.core.BooleanBuilder builder = new com.querydsl.core.BooleanBuilder();
            builder.and(member.nickname.containsIgnoreCase(keyword)
                    .or(member.name.containsIgnoreCase(keyword))
                    .or(contact.value.containsIgnoreCase(keyword)));
            return builder;
        }

        @Test
        @DisplayName("닉네임으로 검색할 수 있다")
        void search_byNickname() {
            // when
            Page<Member> result = memberRepository.search(keywordPredicate("testuser"), PageRequest.of(0, 10));

            // then
            assertThat(result.getContent()).hasSize(1);
            assertThat(result.getContent().get(0).getId()).isEqualTo(testMember.getId());
        }

        @Test
        @DisplayName("이메일로 검색할 수 있다")
        void search_byEmail() {
            // when
            Page<Member> result = memberRepository.search(keywordPredicate("testuser@example.com"), PageRequest.of(0, 10));

            // then
            assertThat(result.getContent()).hasSize(1);
            assertThat(result.getContent().get(0).getId()).isEqualTo(testMember.getId());
        }

        @Test
        @DisplayName("일치하는 결과가 없으면 빈 목록을 반환한다")
        void search_noMatch() {
            // when
            Page<Member> result = memberRepository.search(keywordPredicate("nonexistent"), PageRequest.of(0, 10));

            // then
            assertThat(result.getContent()).isEmpty();
            assertThat(result.getTotalElements()).isZero();
        }
    }

    @Nested
    @DisplayName("findByUsedAndScheduledWithdrawalAtBefore (강제탈퇴 확정 대상 조회)")
    class FindByUsedAndScheduledWithdrawalAtBeforeTest {

        @Test
        @DisplayName("예정일시가 지난 PENDING_WITHDRAWAL 회원을 조회한다")
        void findByUsedAndScheduledWithdrawalAtBefore_returnsExpired() {
            // given
            testMember.scheduleForceWithdrawal(java.time.LocalDateTime.now().minusDays(1));
            memberRepository.save(testMember);

            // when
            List<Member> result = memberRepository.findByUsedAndScheduledWithdrawalAtBefore(
                    MemberStatus.PENDING_WITHDRAWAL, java.time.LocalDateTime.now());

            // then
            assertThat(result).extracting(Member::getId).containsExactly(testMember.getId());
        }

        @Test
        @DisplayName("예정일시가 아직 남은 회원은 조회되지 않는다")
        void findByUsedAndScheduledWithdrawalAtBefore_excludesNotYetDue() {
            // given
            testMember.scheduleForceWithdrawal(java.time.LocalDateTime.now().plusDays(29));
            memberRepository.save(testMember);

            // when
            List<Member> result = memberRepository.findByUsedAndScheduledWithdrawalAtBefore(
                    MemberStatus.PENDING_WITHDRAWAL, java.time.LocalDateTime.now());

            // then
            assertThat(result).isEmpty();
        }
    }
}
