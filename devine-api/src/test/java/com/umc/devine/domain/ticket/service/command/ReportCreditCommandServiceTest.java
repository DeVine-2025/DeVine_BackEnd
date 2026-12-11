package com.umc.devine.domain.ticket.service.command;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.ticket.entity.MemberReportCredit;
import com.umc.devine.domain.ticket.enums.CreditSource;
import com.umc.devine.domain.ticket.exception.TicketException;
import com.umc.devine.domain.ticket.exception.code.TicketErrorReason;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ReportCreditCommandServiceTest extends IntegrationTestSupport {

    @Autowired
    private ReportCreditCommandService reportCreditCommandService;

    @Autowired
    private MemberReportCreditRepository memberReportCreditRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Member member;

    @BeforeEach
    void setUp() {
        member = memberRepository.save(Member.builder()
                .clerkId("test-clerk-id")
                .nickname("tester")
                .used(MemberStatus.ACTIVE)
                .mainType(MemberMainType.DEVELOPER)
                .build());
    }

    @AfterEach
    void tearDown() {
        memberReportCreditRepository.deleteAll();
        memberRepository.deleteAll();
    }

    @Nested
    @DisplayName("initializeCredit")
    class InitializeCredit {

        @Test
        @DisplayName("회원가입 시 초기 크레딧 행이 생성된다")
        void createsCreditRow() {
            reportCreditCommandService.initializeCredit(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getRemainingCount()).isGreaterThanOrEqualTo(0);
        }

        @Test
        @DisplayName("초기 크레딧은 무상분으로 지급된다")
        void grantsAsFreeCredits() {
            reportCreditCommandService.initializeCredit(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getPaidCount()).isZero();
            assertThat(credit.getFreeCount()).isEqualTo(credit.getRemainingCount());
        }

        @Test
        @DisplayName("이미 행이 있으면 예외 없이 무시된다")
        void idempotent() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 1));

            // 예외 발생 없이 통과해야 한다
            reportCreditCommandService.initializeCredit(member);
        }
    }

    @Nested
    @DisplayName("useCreditAtomic")
    class UseCreditAtomic {

        @Test
        @DisplayName("크레딧이 있으면 1 차감된다")
        void deductsOneCredit() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 2));

            reportCreditCommandService.useCreditAtomic(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getRemainingCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("무상분이 있으면 무상분을 먼저 차감하고 FREE를 반환한다")
        void usesFreeCreditFirst() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 1, 1));

            CreditSource source = reportCreditCommandService.useCreditAtomic(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(source).isEqualTo(CreditSource.FREE);
            assertThat(credit.getFreeCount()).isZero();
            assertThat(credit.getPaidCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("무상분이 없으면 유료분을 차감하고 PAID를 반환한다")
        void usesPaidCreditWhenNoFreeCredit() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 1, 0));

            CreditSource source = reportCreditCommandService.useCreditAtomic(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(source).isEqualTo(CreditSource.PAID);
            assertThat(credit.getPaidCount()).isZero();
        }

        @Test
        @DisplayName("크레딧이 0이면 INSUFFICIENT_CREDITS 예외가 발생한다")
        void throwsWhenNoCredits() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 0));

            assertThatThrownBy(() -> reportCreditCommandService.useCreditAtomic(member))
                    .isInstanceOf(TicketException.class)
                    .satisfies(e -> assertThat(((TicketException) e).getReason())
                            .isEqualTo(TicketErrorReason.INSUFFICIENT_CREDITS));
        }
    }

    @Nested
    @DisplayName("refundCreditInCurrentTransaction")
    class RefundCreditInCurrentTransaction {

        @Test
        @DisplayName("환불 시 크레딧이 1 증가한다")
        void addsOneCredit() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 0));

            refundInTransaction(member);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getRemainingCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("무상분으로 차감했던 생성권은 무상분으로 돌려준다")
        void refundsToFreeCredits() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 0));

            refundInTransaction(member, CreditSource.FREE);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getFreeCount()).isEqualTo(1);
            assertThat(credit.getPaidCount()).isZero();
        }

        @Test
        @DisplayName("출처를 모르는 생성권은 유료분으로 돌려준다")
        void refundsToPaidCreditsWhenSourceUnknown() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 0));

            refundInTransaction(member, null);

            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getPaidCount()).isEqualTo(1);
            assertThat(credit.getFreeCount()).isZero();
        }

        @Test
        @DisplayName("크레딧 행이 없으면 예외 없이 누락 처리된다")
        void noExceptionWhenNoCreditRow() {
            // 행 없음 — 예외가 발생하지 않아야 한다
            refundInTransaction(member);

            // 행이 생성되지 않아야 한다
            assertThat(memberReportCreditRepository.findByMember(member)).isEmpty();
        }

        @Test
        @DisplayName("초기 크레딧보다 많이 보유한 경우에도 환불이 막히지 않고 1 증가한다")
        void refundsEvenWhenAboveInitialCount() {
            // given - 결제로 5개 보유 (기본 제공 크레딧 1개보다 많음)
            memberReportCreditRepository.save(MemberReportCredit.of(member, 5));

            // when - 실패 환불
            refundInTransaction(member);

            // then - 상한(initialCount)에 막히지 않고 6으로 증가해야 한다
            MemberReportCredit credit = memberReportCreditRepository.findByMember(member).orElseThrow();
            assertThat(credit.getRemainingCount()).isEqualTo(6);
        }
    }

    private void refundInTransaction(Member member) {
        refundInTransaction(member, CreditSource.PAID);
    }

    private void refundInTransaction(Member member, CreditSource source) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> reportCreditCommandService.refundCreditInCurrentTransaction(member, source));
    }
}
