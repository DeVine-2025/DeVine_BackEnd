package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.entity.Terms;
import com.umc.devine.domain.member.enums.ContactType;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.exception.MemberException;
import com.umc.devine.domain.member.exception.code.MemberErrorReason;
import com.umc.devine.domain.member.repository.ContactRepository;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.repository.TermsRepository;
import com.umc.devine.domain.techstack.dto.TechstackResDTO;
import com.umc.devine.domain.techstack.entity.Techstack;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechName;
import com.umc.devine.domain.techstack.enums.TechstackSource;
import com.umc.devine.domain.techstack.repository.DevTechstackRepository;
import com.umc.devine.domain.techstack.repository.TechstackRepository;
import com.umc.devine.domain.techstack.exception.TechstackException;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import com.umc.devine.domain.image.exception.ImageException;
import com.umc.devine.domain.image.repository.ImageRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemberCommandServiceTest extends IntegrationTestSupport {

    @Autowired
    private MemberCommandService memberCommandService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private TermsRepository termsRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private MemberCategoryRepository memberCategoryRepository;

    @Autowired
    private ContactRepository contactRepository;

    @Autowired
    private TechstackRepository techstackRepository;

    @Autowired
    private DevTechstackRepository devTechstackRepository;

    @Autowired
    private ImageRepository imageRepository;

    @Autowired
    private MemberReportCreditRepository memberReportCreditRepository;

    private Member testMember;
    private Category testCategory;
    private Techstack testTechstack;
    private Terms requiredTerms;
    private List<Terms> allRequiredTerms;

    @BeforeEach
    void setUp() {
        allRequiredTerms = termsRepository.findAllByRequired(true);
        requiredTerms = allRequiredTerms.get(0);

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

    private Member saveMemberWithNickname(String nickname, MemberStatus status) {
        return memberRepository.save(Member.builder()
                .clerkId("clerk_" + nickname)
                .name("다른사용자")
                .nickname(nickname)
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(status)
                .build());
    }

    @Nested
    @DisplayName("회원가입")
    class SignupTest {

        @Test
        @DisplayName("회원가입 성공")
        void signup_success() {
            // given
            ClerkPrincipal principal = new ClerkPrincipal(
                    "clerk_new_user",
                    "newuser@example.com",
                    "새사용자",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder()
                                    .termsId(t.getId())
                                    .agreed(true)
                                    .build())
                            .toList())
                    .nickname("newuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when
            MemberResDTO.SignupResultDTO result = memberCommandService.signup(principal, dto);

            // then
            assertThat(result.nickname()).isEqualTo("newuser");
            assertThat(result.mainType()).isEqualTo(MemberMainType.DEVELOPER);

            Member savedMember = memberRepository.findByNickname("newuser").orElseThrow();
            assertThat(savedMember.getClerkId()).isEqualTo("clerk_new_user");
            assertThat(memberReportCreditRepository.findByMember(savedMember))
                    .isPresent()
                    .get()
                    .extracting("remainingCount")
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("Clerk 이름이 10자를 넘어도 회원가입되고 이름이 그대로 저장된다")
        void signup_longName() {
            String longName = "Seungmin Noh Long Display Name";
            ClerkPrincipal principal = new ClerkPrincipal("clerk_long_name", "long@example.com", longName, null);

            memberCommandService.signup(principal, signupDto("longname"));

            assertThat(memberRepository.findByNickname("longname").orElseThrow().getName()).isEqualTo(longName);
        }

        @Test
        @DisplayName("Clerk 이름이 최대 길이를 넘으면 최대 길이로 잘라 저장한다")
        void signup_nameOverMaxLength() {
            String tooLong = "가".repeat(Member.NAME_MAX_LENGTH + 20);
            ClerkPrincipal principal = new ClerkPrincipal("clerk_too_long_name", "toolong@example.com", tooLong, null);

            memberCommandService.signup(principal, signupDto("toolongname"));

            assertThat(memberRepository.findByNickname("toolongname").orElseThrow().getName())
                    .isEqualTo("가".repeat(Member.NAME_MAX_LENGTH));
        }

        private MemberReqDTO.SignupDTO signupDto(String nickname) {
            return MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder().termsId(t.getId()).agreed(true).build())
                            .toList())
                    .nickname(nickname)
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();
        }

        @Test
        @DisplayName("존재하지 않는 프로필 이미지 URL 사용 시 예외 발생")
        void signup_imageNotFound() {
            // given
            ClerkPrincipal principal = new ClerkPrincipal("clerk_img_fail", "img@example.com", "이미지실패", null);
            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder().termsId(t.getId()).agreed(true).build())
                            .toList())
                    .nickname("imgfail")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .imageUrl("https://invalid-image-url.com/profile.jpg")
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(ImageException.class);
        }

        @Test
        @DisplayName("필수 약관이 여러 개일 때 하나라도 미동의 시 예외 발생")
        void signup_multipleRequiredTerms() {
            // given
            Terms requiredTerms2 = termsRepository.findAllByRequired(true).stream()
                    .filter(t -> !t.getId().equals(requiredTerms.getId()))
                    .findFirst().orElseThrow();

            ClerkPrincipal principal = new ClerkPrincipal("clerk_terms_fail", "terms@example.com", "약관실패", null);
            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(List.of(
                            MemberReqDTO.AgreementDTO.builder().termsId(requiredTerms.getId()).agreed(true).build(),
                            MemberReqDTO.AgreementDTO.builder().termsId(requiredTerms2.getId()).agreed(false).build() // 하나 미동의
                    ))
                    .nickname("termsfail")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(MemberException.class);
        }

        @ParameterizedTest
        @EnumSource(value = MemberStatus.class, names = {"INACTIVE", "SUSPENDED", "PENDING_WITHDRAWAL", "DELETED"})
        @DisplayName("ACTIVE가 아닌 회원이 새 닉네임으로 가입을 요청해도 ALREADY_REGISTERED로 거부된다 (강제탈퇴 확정 회원 포함)")
        void signup_alreadyRegisteredNonActiveMember(MemberStatus status) {
            // given
            Member existing = saveMemberWithNickname("existinguser", status);

            ClerkPrincipal principal = new ClerkPrincipal(
                    existing.getClerkId(),
                    "existing@example.com",
                    "기존사용자",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder()
                                    .termsId(t.getId())
                                    .agreed(true)
                                    .build())
                            .toList())
                    .nickname("brandnewuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(MemberException.class)
                    .satisfies(e -> assertThat(((MemberException) e).getReason())
                            .isEqualTo(MemberErrorReason.ALREADY_REGISTERED));
        }

        @Test
        @DisplayName("탈퇴로 익명화된 회원의 Clerk 계정으로는 다시 가입할 수 있다")
        void signup_clerkIdOfWithdrawnMember() {
            // given
            Member withdrawn = saveMemberWithNickname("leaver", MemberStatus.PENDING_WITHDRAWAL);
            String clerkId = withdrawn.getClerkId();
            withdrawn.anonymizeForWithdrawal();
            memberRepository.flush();

            ClerkPrincipal principal = new ClerkPrincipal(
                    clerkId,
                    "leaver@example.com",
                    "재가입",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder()
                                    .termsId(t.getId())
                                    .agreed(true)
                                    .build())
                            .toList())
                    .nickname("rejoiner")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when
            MemberResDTO.SignupResultDTO result = memberCommandService.signup(principal, dto);

            // then
            assertThat(result.nickname()).isEqualTo("rejoiner");
        }

        @Test
        @DisplayName("기 가입 회원의 경우 예외 발생")
        void signup_alreadyRegistered() {
            // given
            ClerkPrincipal principal = new ClerkPrincipal(
                    "clerk_test_123",
                    "test@example.com",
                    "테스트",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(List.of(
                            MemberReqDTO.AgreementDTO.builder()
                                    .termsId(requiredTerms.getId())
                                    .agreed(true)
                                    .build()
                    ))
                    .nickname("duplicateuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(MemberException.class);
        }

        @ParameterizedTest
        @EnumSource(value = MemberStatus.class, names = {"ACTIVE", "INACTIVE", "SUSPENDED", "PENDING_WITHDRAWAL", "DELETED"})
        @DisplayName("다른 회원이 쓰는 닉네임으로 가입하면 회원 상태와 무관하게 NICKNAME_DUPLICATED로 거부된다")
        void signup_duplicateNickname(MemberStatus status) {
            // given
            saveMemberWithNickname("takenuser", status);

            ClerkPrincipal principal = new ClerkPrincipal(
                    "clerk_new_user_dup",
                    "dup@example.com",
                    "새사용자",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder()
                                    .termsId(t.getId())
                                    .agreed(true)
                                    .build())
                            .toList())
                    .nickname("takenuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(MemberException.class)
                    .satisfies(e -> assertThat(((MemberException) e).getReason())
                            .isEqualTo(MemberErrorReason.NICKNAME_DUPLICATED));
        }

        @Test
        @DisplayName("탈퇴로 익명화된 회원이 쓰던 닉네임으로는 가입할 수 있다")
        void signup_nicknameOfWithdrawnMember() {
            // given
            Member withdrawn = saveMemberWithNickname("takenuser", MemberStatus.PENDING_WITHDRAWAL);
            withdrawn.anonymizeForWithdrawal();
            memberRepository.flush();

            ClerkPrincipal principal = new ClerkPrincipal(
                    "clerk_new_user_reuse",
                    "reuse@example.com",
                    "새사용자",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(allRequiredTerms.stream()
                            .map(t -> MemberReqDTO.AgreementDTO.builder()
                                    .termsId(t.getId())
                                    .agreed(true)
                                    .build())
                            .toList())
                    .nickname("takenuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when
            MemberResDTO.SignupResultDTO result = memberCommandService.signup(principal, dto);

            // then
            assertThat(result.nickname()).isEqualTo("takenuser");
        }

        @Test
        @DisplayName("필수 약관 미동의 시 예외 발생")
        void signup_requiredTermsNotAgreed() {
            // given
            ClerkPrincipal principal = new ClerkPrincipal(
                    "clerk_new_user_2",
                    "newuser2@example.com",
                    "새사용자2",
                    null
            );

            MemberReqDTO.SignupDTO dto = MemberReqDTO.SignupDTO.builder()
                    .agreements(List.of(
                            MemberReqDTO.AgreementDTO.builder()
                                    .termsId(requiredTerms.getId())
                                    .agreed(false)
                                    .build()
                    ))
                    .nickname("newuser2")
                    .mainType(MemberMainType.DEVELOPER)
                    .categoryIds(List.of(testCategory.getId()))
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.signup(principal, dto))
                    .isInstanceOf(MemberException.class);
        }
    }

    @Nested
    @DisplayName("회원 정보 수정")
    class UpdateMemberTest {

        @Test
        @DisplayName("회원 정보 수정 성공")
        void updateMember_success() {
            // given
            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .nickname("updateduser")
                    .body("자기소개 수정")
                    .address("서울시 강남구")
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.member().nickname()).isEqualTo("updateduser");
            assertThat(result.member().body()).isEqualTo("자기소개 수정");
            assertThat(result.member().address()).isEqualTo("서울시 강남구");
        }

        @Test
        @DisplayName("중복 닉네임으로 수정 시 예외 발생")
        void updateMember_duplicateNickname() {
            // given
            Member anotherMember = memberRepository.save(Member.builder()
                    .clerkId("clerk_another_123")
                    .name("다른사용자")
                    .nickname("anotheruser")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .nickname("anotheruser")
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.updateMember(testMember, dto))
                    .isInstanceOf(MemberException.class);
        }

        @ParameterizedTest
        @EnumSource(value = MemberStatus.class, names = {"INACTIVE", "SUSPENDED", "PENDING_WITHDRAWAL", "DELETED"})
        @DisplayName("ACTIVE가 아닌 회원이 쓰는 닉네임으로 수정해도 NICKNAME_DUPLICATED로 거부된다")
        void updateMember_duplicateNicknameOfNonActiveMember(MemberStatus status) {
            // given
            saveMemberWithNickname("takenuser", status);

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .nickname("takenuser")
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.updateMember(testMember, dto))
                    .isInstanceOf(MemberException.class)
                    .satisfies(e -> assertThat(((MemberException) e).getReason())
                            .isEqualTo(MemberErrorReason.NICKNAME_DUPLICATED));
        }

        @Test
        @DisplayName("기존 닉네임 유지 시 성공")
        void updateMember_sameNickname() {
            // given
            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .nickname("testuser")
                    .body("자기소개만 수정")
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.member().nickname()).isEqualTo("testuser");
            assertThat(result.member().body()).isEqualTo("자기소개만 수정");
        }

        @Test
        @DisplayName("카테고리 업데이트 성공")
        void updateMember_categoryUpdate_success() {
            // given
            Category newCategory = categoryRepository.findByGenre(CategoryGenre.FINTECH).orElseThrow();

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .domains(new CategoryGenre[] {CategoryGenre.FINTECH})
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.domains()).hasSize(1);
            assertThat(result.domains()).contains(CategoryGenre.FINTECH);
        }

        @Test
        @DisplayName("빈 카테고리 배열로 수정 시 예외 발생")
        void updateMember_emptyCategories_throwsException() {
            // given
            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .domains(new CategoryGenre[] {})
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.updateMember(testMember, dto))
                    .isInstanceOf(MemberException.class);
        }

        @Test
        @DisplayName("연락처 업데이트 성공")
        void updateMember_contactUpdate_success() {
            // given
            MemberReqDTO.ContactDTO contactDTO = MemberReqDTO.ContactDTO.builder()
                    .type(ContactType.EMAIL)
                    .value("updated@example.com")
                    .build();

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .contacts(new MemberReqDTO.ContactDTO[] {contactDTO})
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.contacts()).hasSize(1);
            assertThat(result.contacts().get(0).value()).isEqualTo("updated@example.com");
        }

        @Test
        @DisplayName("빈 연락처 배열로 수정 시 기존 연락처 전체 삭제")
        void updateMember_emptyContacts_deletesAll() {
            // given
            saveContacts(ContactType.EMAIL, ContactType.GITHUB);

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .contacts(new MemberReqDTO.ContactDTO[] {})
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.contacts()).isEmpty();
            assertThat(contactRepository.findAllByMember(testMember)).isEmpty();
        }

        @Test
        @DisplayName("연락처 필드가 없으면 기존 연락처 유지")
        void updateMember_nullContacts_keepsExisting() {
            // given
            saveContacts(ContactType.EMAIL, ContactType.GITHUB);

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .body("자기소개만 수정")
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.contacts())
                    .extracting(MemberResDTO.ContactDTO::type)
                    .containsExactlyInAnyOrder(ContactType.EMAIL, ContactType.GITHUB);
        }

        @Test
        @DisplayName("연락처 수정 시 기존 연락처를 새 값으로 교체")
        void updateMember_contacts_replacesExisting() {
            // given
            saveContacts(ContactType.EMAIL, ContactType.GITHUB);

            MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                    .contacts(new MemberReqDTO.ContactDTO[] {
                            MemberReqDTO.ContactDTO.builder()
                                    .type(ContactType.LINKEDIN)
                                    .value("https://linkedin.com/in/test")
                                    .build()
                    })
                    .build();

            // when
            MemberResDTO.MemberProfileDTO result = memberCommandService.updateMember(testMember, dto);

            // then
            assertThat(result.contacts()).hasSize(1);
            assertThat(result.contacts().get(0).value()).isEqualTo("https://linkedin.com/in/test");
        }

        private void saveContacts(ContactType... types) {
            MemberReqDTO.ContactDTO[] contacts = Arrays.stream(types)
                    .map(type -> MemberReqDTO.ContactDTO.builder()
                            .type(type)
                            .value(type.name().toLowerCase() + "-value")
                            .build())
                    .toArray(MemberReqDTO.ContactDTO[]::new);
            memberCommandService.updateMember(testMember, MemberReqDTO.UpdateMemberDTO.builder()
                    .contacts(contacts)
                    .build());
        }
    }

    @Nested
    @DisplayName("기술 스택 추가")
    class AddMemberTechstacksTest {

        @Test
        @DisplayName("기술 스택 추가 성공")
        void addMemberTechstacks_success() {
            // given
            Techstack newTechstack = techstackRepository.findByName(TechName.SPRINGBOOT).orElseThrow();

            MemberReqDTO.AddTechstackDTO dto = MemberReqDTO.AddTechstackDTO.builder()
                    .techstackIds(new Long[] {newTechstack.getId()})
                    .build();

            // when
            TechstackResDTO.DevTechstackListDTO result = memberCommandService.addMemberTechstacks(testMember, dto);

            // then
            assertThat(result.techstacks()).hasSize(1);
        }

        @Test
        @DisplayName("중복 기술 스택 추가 시 예외 발생")
        void addMemberTechstacks_alreadyExists() {
            // given
            DevTechstack existing = DevTechstack.builder()
                    .member(testMember)
                    .techstack(testTechstack)
                    .source(TechstackSource.MANUAL)
                    .build();
            devTechstackRepository.save(existing);

            MemberReqDTO.AddTechstackDTO dto = MemberReqDTO.AddTechstackDTO.builder()
                    .techstackIds(new Long[] {testTechstack.getId()})
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.addMemberTechstacks(testMember, dto))
                    .isInstanceOf(MemberException.class);
        }
    }

    @Nested
    @DisplayName("회원 탈퇴")
    class WithdrawTest {

        @Test
        @DisplayName("회원 탈퇴 시 상태가 DELETED로 변경된다")
        void withdraw_success() {
            // when
            memberCommandService.withdraw(testMember);

            // then
            assertThat(testMember.getUsed()).isEqualTo(MemberStatus.DELETED);
            
            // 리포지토리 조회 시에도 반영되었는지 확인
            // 리포지토리 쿼리에 used='ACTIVE' 조건이 있으므로 조회되지 않아야 함
            assertThat(memberRepository.findByNickname("testuser")).isEmpty();
        }
    }

    @Nested
    @DisplayName("기술 스택 삭제 상세 검증")
    class RemoveTechstackDetailTest {

        @Test
        @DisplayName("존재하지 않는 기술 스택 ID를 삭제하려 하면 예외가 발생한다")
        void removeMemberTechstacks_notFound() {
            // given
            MemberReqDTO.RemoveTechstackDTO dto = MemberReqDTO.RemoveTechstackDTO.builder()
                    .techstackIds(new Long[] {999L}) // 존재하지 않는 ID
                    .build();

            // when & then
            assertThatThrownBy(() -> memberCommandService.removeMemberTechstacks(testMember, dto))
                    .isInstanceOf(TechstackException.class);
        }
    }
}
