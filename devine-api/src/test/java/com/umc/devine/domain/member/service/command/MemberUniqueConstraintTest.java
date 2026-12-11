package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.exception.MemberException;
import com.umc.devine.domain.member.exception.code.MemberErrorReason;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.repository.TermsRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

/**
 * 같은 닉네임이나 같은 계정으로 동시에 가입·수정하면 두 요청이 모두 중복 사전 검사를 통과할 수 있다.
 * 사전 검사가 놓친 경우를 재현하기 위해 검사만 false로 고정하고 유일 제약(uk_member_nickname, uk_member_clerk_id)은 실제 DB에 맡긴다.
 */
class MemberUniqueConstraintTest extends IntegrationTestSupport {

    private static final String TAKEN_NICKNAME = "takenuser";

    @Autowired private MemberCommandService memberCommandService;
    @Autowired private TermsRepository termsRepository;
    @Autowired private CategoryRepository categoryRepository;
    @MockitoSpyBean private MemberRepository memberRepository;

    @BeforeEach
    void setUp() {
        saveMember("clerk_taken", TAKEN_NICKNAME);
    }

    @Test
    @DisplayName("가입 시 사전 검사를 통과했더라도 닉네임 유일 제약에 걸리면 NICKNAME_DUPLICATED로 거부된다")
    void signup_rejectsWhenUniqueConstraintViolatedAfterPreCheck() {
        doReturn(false).when(memberRepository).existsByNicknameInAnyStatus(any());

        assertThatThrownBy(() -> memberCommandService.signup(newPrincipal(), signupDto(TAKEN_NICKNAME)))
                .isInstanceOf(MemberException.class)
                .satisfies(e -> assertThat(((MemberException) e).getReason())
                        .isEqualTo(MemberErrorReason.NICKNAME_DUPLICATED));
    }

    @Test
    @DisplayName("프로필 수정 시 사전 검사를 통과했더라도 닉네임 유일 제약에 걸리면 NICKNAME_DUPLICATED로 거부된다")
    void updateMember_rejectsWhenUniqueConstraintViolatedAfterPreCheck() {
        Member member = saveMember("clerk_updater", "updater");
        doReturn(false).when(memberRepository).existsByNicknameInAnyStatus(any());

        MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                .nickname(TAKEN_NICKNAME)
                .build();

        assertThatThrownBy(() -> memberCommandService.updateMember(member, dto))
                .isInstanceOf(MemberException.class)
                .satisfies(e -> assertThat(((MemberException) e).getReason())
                        .isEqualTo(MemberErrorReason.NICKNAME_DUPLICATED));
    }

    @Test
    @DisplayName("가입 시 사전 검사를 통과했더라도 clerkId 유일 제약에 걸리면 ALREADY_REGISTERED로 거부된다")
    void signup_rejectsWhenClerkIdUniqueConstraintViolatedAfterPreCheck() {
        doReturn(false).when(memberRepository).existsByClerkIdInAnyStatus(any());
        ClerkPrincipal existing = new ClerkPrincipal("clerk_taken", "taken@example.com", "기존사용자", null);

        assertThatThrownBy(() -> memberCommandService.signup(existing, signupDto("freshuser")))
                .isInstanceOf(MemberException.class)
                .satisfies(e -> assertThat(((MemberException) e).getReason())
                        .isEqualTo(MemberErrorReason.ALREADY_REGISTERED));
    }

    @Test
    @DisplayName("닉네임·clerkId 유일 제약이 아닌 다른 무결성 위반은 중복 오류로 바꾸지 않고 그대로 던진다")
    void signup_rethrowsOtherIntegrityViolation() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("다른 제약 위반");
        doThrow(other).when(memberRepository).saveAndFlush(any());

        assertThatThrownBy(() -> memberCommandService.signup(newPrincipal(), signupDto("freshuser")))
                .isSameAs(other);
    }

    private Member saveMember(String clerkId, String nickname) {
        return memberRepository.saveAndFlush(Member.builder()
                .clerkId(clerkId)
                .name("테스트")
                .nickname(nickname)
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }

    private ClerkPrincipal newPrincipal() {
        return new ClerkPrincipal("clerk_new_user", "newuser@example.com", "새사용자", null);
    }

    private MemberReqDTO.SignupDTO signupDto(String nickname) {
        Category category = categoryRepository.findByGenre(CategoryGenre.HEALTHCARE).orElseThrow();
        return MemberReqDTO.SignupDTO.builder()
                .agreements(termsRepository.findAllByRequired(true).stream()
                        .map(t -> MemberReqDTO.AgreementDTO.builder()
                                .termsId(t.getId())
                                .agreed(true)
                                .build())
                        .toList())
                .nickname(nickname)
                .mainType(MemberMainType.DEVELOPER)
                .categoryIds(List.of(category.getId()))
                .build();
    }
}
