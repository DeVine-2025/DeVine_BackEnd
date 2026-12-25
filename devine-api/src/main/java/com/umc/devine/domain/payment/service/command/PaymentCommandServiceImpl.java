package com.umc.devine.domain.payment.service.command;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.coupon.entity.MemberCoupon;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import com.umc.devine.domain.coupon.helper.CouponDiscountCalculator;
import com.umc.devine.domain.coupon.repository.CouponRepository;
import com.umc.devine.domain.coupon.repository.MemberCouponRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.payment.converter.PaymentConverter;
import com.umc.devine.domain.payment.dto.PaymentReqDTO;
import com.umc.devine.domain.payment.dto.PaymentResDTO;
import com.umc.devine.domain.payment.entity.Payment;
import com.umc.devine.domain.payment.entity.Transaction;
import com.umc.devine.domain.payment.enums.PaymentMethod;
import com.umc.devine.domain.payment.exception.PaymentException;
import com.umc.devine.domain.payment.exception.code.PaymentErrorReason;
import com.umc.devine.domain.payment.repository.PaymentRepository;
import com.umc.devine.domain.ticket.entity.MemberReportCredit;
import com.umc.devine.domain.ticket.entity.PaymentTicket;
import com.umc.devine.domain.ticket.entity.TicketProduct;
import com.umc.devine.domain.ticket.exception.TicketException;
import com.umc.devine.domain.ticket.exception.code.TicketErrorReason;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import com.umc.devine.domain.ticket.repository.PaymentTicketRepository;
import com.umc.devine.domain.ticket.repository.TicketProductRepository;
import com.umc.devine.infrastructure.portone.PortOneClient;
import com.umc.devine.infrastructure.portone.dto.PortOnePaymentResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentCommandServiceImpl implements PaymentCommandService {

    private final PaymentRepository paymentRepository;
    private final PortOneClient portOneClient;
    private final TransactionTemplate transactionTemplate;
    private final TicketProductRepository ticketProductRepository;
    private final PaymentTicketRepository paymentTicketRepository;
    private final MemberReportCreditRepository memberReportCreditRepository;
    private final MemberRepository memberRepository;
    private final MemberCouponRepository memberCouponRepository;
    private final CouponRepository couponRepository;
    private final CouponDiscountCalculator couponDiscountCalculator;
    private final ObjectMapper objectMapper;

    @Override
    public PaymentResDTO.PaymentDTO completePayment(PaymentReqDTO.CompletePaymentDTO request, Member member) {
        // 1. 멱등성 체크 (웹훅이 먼저 처리한 본인 결제는 기존 결과를 반환)
        Optional<PaymentResDTO.PaymentDTO> processed = findProcessedPayment(request.paymentId(), member);
        if (processed.isPresent()) {
            return processed.get();
        }
        if (paymentRepository.existsByPortonePaymentId(request.paymentId())) {
            throw new PaymentException(PaymentErrorReason.ALREADY_PROCESSED_PAYMENT);
        }

        try {
            return processPayment(request, member);
        } catch (PaymentException | CouponException e) {
            return findProcessedPayment(request.paymentId(), member).orElseThrow(() -> e);
        }
    }

    private Optional<PaymentResDTO.PaymentDTO> findProcessedPayment(String portonePaymentId, Member member) {
        return paymentRepository.findByPortonePaymentIdAndMemberWithTransactions(portonePaymentId, member)
                .map(PaymentConverter::toPaymentDTO);
    }

    private PaymentResDTO.PaymentDTO processPayment(PaymentReqDTO.CompletePaymentDTO request, Member member) {
        // 2. 중복 상품 검증
        long distinctCount = request.items().stream()
                .map(PaymentReqDTO.TicketPurchaseItem::ticketProductId)
                .distinct().count();
        if (distinctCount != request.items().size()) {
            throw new PaymentException(PaymentErrorReason.DUPLICATE_TICKET_PRODUCT);
        }

        // 3. 티켓 상품 유효성 검증 (트랜잭션 밖 — DB 커넥션 점유 방지)
        List<TicketProduct> ticketProducts = validateAndGetProducts(request.items());

        long originalAmount = calculateExpectedAmount(request.items(), ticketProducts);

        // 4. 쿠폰 검증 및 할인 계산 (트랜잭션 밖 — 1차 검증)
        List<Long> ticketProductIds = ticketProductIds(request.items());
        MemberCoupon memberCoupon = resolveAndValidateCoupon(request.memberCouponId(), member, ticketProductIds);
        long finalAmount = applyDiscount(memberCoupon, originalAmount, ticketProductIds);

        // 5. PortOne API에서 결제 정보 조회 (트랜잭션 밖 — DB 커넥션 점유 방지)
        PortOnePaymentResponse portOneResponse = portOneClient.getPayment(request.paymentId());

        // 6. 결제 상태 검증
        if (!"PAID".equals(portOneResponse.status())) {
            throw new PaymentException(PaymentErrorReason.PAYMENT_NOT_PAID);
        }

        // 7. 결제 소유자 검증 (customData.clerkId == 현재 사용자)
        verifyPaymentOwner(portOneResponse, member);

        // 8. 결제 금액 검증 (PortOne 실결제 금액 == 쿠폰 적용 후 금액)
        if (!Long.valueOf(finalAmount).equals(portOneResponse.amount().total())) {
            throw new PaymentException(PaymentErrorReason.AMOUNT_MISMATCH);
        }

        // 9. Payment, Transaction, PaymentTicket 저장, 쿠폰 사용 처리, 크레딧 지급 (트랜잭션 안)
        try {
            Payment savedPayment = persistPaymentInTransaction(
                    () -> PaymentConverter.toPayment(request, member, portOneResponse),
                    portOneResponse, request.items(), ticketProducts, member,
                    request.memberCouponId(), ticketProductIds);
            return PaymentConverter.toPaymentDTO(savedPayment);
        } catch (DataIntegrityViolationException e) {
            throw new PaymentException(PaymentErrorReason.ALREADY_PROCESSED_PAYMENT);
        }
    }

    @Override
    public PaymentResDTO.PaymentDTO freePayment(PaymentReqDTO.FreePaymentDTO request, Member member) {
        // 1. 중복 상품 검증
        long distinctCount = request.items().stream()
                .map(PaymentReqDTO.TicketPurchaseItem::ticketProductId)
                .distinct().count();
        if (distinctCount != request.items().size()) {
            throw new PaymentException(PaymentErrorReason.DUPLICATE_TICKET_PRODUCT);
        }

        // 2. 티켓 상품 유효성 검증
        List<TicketProduct> ticketProducts = validateAndGetProducts(request.items());

        // 3. 서버 측 원금 검증
        long originalAmount = calculateExpectedAmount(request.items(), ticketProducts);
        if (!request.originalAmount().equals(originalAmount)) {
            throw new PaymentException(PaymentErrorReason.AMOUNT_MISMATCH);
        }

        // 4. 쿠폰 검증 및 할인 계산 (0원 결제는 쿠폰이 필수)
        List<Long> ticketProductIds = ticketProductIds(request.items());
        MemberCoupon memberCoupon = resolveAndValidateCoupon(request.memberCouponId(), member, ticketProductIds);
        long finalAmount = applyDiscount(memberCoupon, originalAmount, ticketProductIds);

        // 5. 실제로 0원인지 확인 (0원이 아니면 일반 결제 사용 요구)
        if (finalAmount > 0) {
            throw new PaymentException(PaymentErrorReason.FREE_PAYMENT_AMOUNT_NOT_ZERO);
        }

        String freePaymentId = "FREE_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();

        try {
            Payment savedPayment = persistPaymentInTransaction(
                    () -> Payment.builder()
                            .portonePaymentId(freePaymentId)
                            .member(member)
                            .orderName(request.orderName())
                            .amount(0L)
                            .currency("KRW")
                            .build(),
                    null, request.items(), ticketProducts, member,
                    request.memberCouponId(), ticketProductIds);
            return PaymentConverter.toPaymentDTO(savedPayment);
        } catch (DataIntegrityViolationException e) {
            throw new PaymentException(PaymentErrorReason.ALREADY_PROCESSED_PAYMENT);
        }
    }

    private List<Long> ticketProductIds(List<PaymentReqDTO.TicketPurchaseItem> items) {
        return items.stream().map(PaymentReqDTO.TicketPurchaseItem::ticketProductId).toList();
    }

    /**
     * 트랜잭션 밖에서의 1차 쿠폰 검증(소유권 + 사용가능 여부 + 적용대상 상품). 락 없이 fail-fast 용도이며,
     * 실제 사용 확정은 결제 저장 트랜잭션 안의 {@link #useCouponIfPresent}에서 락을 걸고 재검증한다.
     */
    private MemberCoupon resolveAndValidateCoupon(Long memberCouponId, Member member, List<Long> ticketProductIds) {
        if (memberCouponId == null) return null;

        MemberCoupon memberCoupon = memberCouponRepository.findByIdAndMember(memberCouponId, member)
                .orElseThrow(() -> new CouponException(CouponErrorReason.MEMBER_COUPON_NOT_FOUND));
        if (!memberCoupon.isAvailable()) {
            throw new CouponException(CouponErrorReason.COUPON_ALREADY_USED);
        }
        couponDiscountCalculator.validate(memberCoupon.getCoupon(), ticketProductIds);
        return memberCoupon;
    }

    private long applyDiscount(MemberCoupon memberCoupon, long originalAmount, List<Long> ticketProductIds) {
        if (memberCoupon == null) return originalAmount;
        return couponDiscountCalculator.calculate(originalAmount, memberCoupon.getCoupon(), ticketProductIds).finalAmount();
    }

    /**
     * 쿠폰 행을 잠그고(SELECT FOR UPDATE) 재검증한 뒤 사용 처리한다.
     * PortOne 결제 완료 후 동시 요청으로 같은 쿠폰이 이중 사용되는 것을 원천 차단하기 위함.
     */
    private void useCouponIfPresent(Long memberCouponId, Member member, Payment payment, List<Long> ticketProductIds) {
        if (memberCouponId == null) return;

        MemberCoupon locked = memberCouponRepository.findByIdAndMemberWithLock(memberCouponId, member)
                .orElseThrow(() -> new CouponException(CouponErrorReason.MEMBER_COUPON_NOT_FOUND));
        if (!locked.isAvailable()) {
            throw new CouponException(CouponErrorReason.COUPON_ALREADY_USED);
        }
        couponDiscountCalculator.validate(locked.getCoupon(), ticketProductIds);

        locked.use(payment);
        couponRepository.incrementUsedCountById(locked.getCoupon().getId());
    }

    @Override
    public void handleWebhookPayment(String portonePaymentId) {
        // 이미 처리된 결제면 무시 (멱등성)
        if (paymentRepository.existsByPortonePaymentId(portonePaymentId)) {
            log.info("웹훅: 이미 처리된 결제 - paymentId: {}", portonePaymentId);
            return;
        }

        // PortOne API에서 결제 정보 조회
        PortOnePaymentResponse portOneResponse = portOneClient.getPayment(portonePaymentId);
        if (!"PAID".equals(portOneResponse.status())) {
            log.info("웹훅: 결제 미완료 상태 - paymentId: {}, status: {}", portonePaymentId, portOneResponse.status());
            return;
        }

        // 예: {"clerkId": "user_xxx", "items": [{"ticketProductId": 1, "quantity": 2}], "orderName": "...", "memberCouponId": 5}
        if (portOneResponse.customData() == null) {
            log.warn("웹훅: customData 없음 - paymentId: {}", portonePaymentId);
            return;
        }

        PaymentReqDTO.WebhookCustomDataDTO customData;
        try {
            customData = parseCustomData(portOneResponse.customData());
        } catch (JsonProcessingException e) {
            log.error("웹훅: customData 파싱 실패 - paymentId: {}", portonePaymentId, e);
            return;
        }

        String clerkId = customData.clerkId();
        String orderName = customData.orderName() != null ? customData.orderName() : "웹훅 결제";
        if (clerkId == null) {
            log.error("웹훅: customData에 clerkId 없음 - paymentId: {}", portonePaymentId);
            return;
        }

        Member member = memberRepository.findByClerkId(clerkId).orElse(null);
        if (member == null) {
            log.error("웹훅: 존재하지 않는 회원 - paymentId: {}, clerkId: {}", portonePaymentId, clerkId);
            return;
        }

        // 상품 목록 검증
        List<PaymentReqDTO.TicketPurchaseItem> items = customData.items();
        if (items == null || items.isEmpty()
                || items.stream().anyMatch(item -> item.ticketProductId() == null
                        || item.quantity() == null || item.quantity() <= 0)
                || items.stream().map(PaymentReqDTO.TicketPurchaseItem::ticketProductId).distinct().count() != items.size()) {
            log.error("웹훅: customData에 items 없음 또는 형식 오류 - paymentId: {}", portonePaymentId);
            return;
        }

        List<TicketProduct> ticketProducts = items.stream()
                .map(item -> ticketProductRepository.findById(item.ticketProductId()).orElse(null))
                .toList();

        if (ticketProducts.stream().anyMatch(p -> p == null || !p.getActive())) {
            log.error("웹훅: 유효하지 않은 상품 포함 - paymentId: {}", portonePaymentId);
            return;
        }

        // 쿠폰 파싱 및 검증 (실패하면 웹훅 처리를 중단하고 로그만 남김 — /complete API 쪽에서 정상 처리되는 것으로 기대)
        List<Long> ticketProductIds = ticketProductIds(items);
        Long memberCouponId = customData.memberCouponId();
        MemberCoupon memberCoupon;
        try {
            memberCoupon = resolveAndValidateCoupon(memberCouponId, member, ticketProductIds);
        } catch (CouponException e) {
            log.error("웹훅: 쿠폰 검증 실패 - paymentId: {}, memberCouponId: {}, reason: {}",
                    portonePaymentId, memberCouponId, e.getReason().getMessage());
            return;
        }

        // 금액 검증 (쿠폰 할인 반영 후 최종 금액 기준)
        long originalAmount = calculateExpectedAmount(items, ticketProducts);
        long finalAmount = applyDiscount(memberCoupon, originalAmount, ticketProductIds);
        if (finalAmount != portOneResponse.amount().total()) {
            log.error("웹훅: 금액 불일치 - paymentId: {}, expected: {}, actual: {}",
                    portonePaymentId, finalAmount, portOneResponse.amount().total());
            return;
        }

        try {
            persistPaymentInTransaction(
                    () -> Payment.builder()
                            .portonePaymentId(portonePaymentId)
                            .member(member)
                            .orderName(orderName)
                            .amount(portOneResponse.amount().total())
                            .currency(portOneResponse.currency())
                            .build(),
                    portOneResponse, items, ticketProducts, member, memberCouponId, ticketProductIds);
            log.info("웹훅: 결제 처리 완료 - paymentId: {}, clerkId: {}", portonePaymentId, clerkId);
        } catch (DataIntegrityViolationException e) {
            // 동시에 /complete API 호출로 이미 처리됨
            log.info("웹훅: 동시 처리로 이미 저장됨 - paymentId: {}", portonePaymentId);
        }
    }

    /**
     * 크레딧 행을 보장한 뒤, Payment/Transaction/PaymentTicket 저장과 쿠폰 사용 처리를 하나의 트랜잭션으로 묶는다.
     * completePayment/freePayment/handleWebhookPayment가 공통으로 사용하며, Payment 생성 방식만 각자 다르다.
     */
    private Payment persistPaymentInTransaction(Supplier<Payment> paymentSupplier,
                                                 PortOnePaymentResponse portOneResponse,
                                                 List<PaymentReqDTO.TicketPurchaseItem> items,
                                                 List<TicketProduct> ticketProducts, Member member,
                                                 Long memberCouponId, List<Long> ticketProductIds) {
        ensureCreditRowExists(member);
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            Payment payment = paymentSupplier.get();
            Payment savedPayment = savePaymentWithTickets(payment, portOneResponse, items, ticketProducts, member);
            useCouponIfPresent(memberCouponId, member, savedPayment, ticketProductIds);
            return savedPayment;
        }));
    }

    private PaymentReqDTO.WebhookCustomDataDTO parseCustomData(String rawCustomData) throws JsonProcessingException {
        return objectMapper.readValue(rawCustomData, PaymentReqDTO.WebhookCustomDataDTO.class);
    }

    private List<TicketProduct> validateAndGetProducts(List<PaymentReqDTO.TicketPurchaseItem> items) {
        return items.stream()
                .map(item -> {
                    TicketProduct product = ticketProductRepository.findById(item.ticketProductId())
                            .orElseThrow(() -> new TicketException(TicketErrorReason.PRODUCT_NOT_FOUND));
                    if (!product.getActive()) {
                        throw new TicketException(TicketErrorReason.PRODUCT_NOT_ACTIVE);
                    }
                    return product;
                })
                .toList();
    }

    private long calculateExpectedAmount(List<PaymentReqDTO.TicketPurchaseItem> items, List<TicketProduct> ticketProducts) {
        long expectedAmount = 0;
        for (int i = 0; i < items.size(); i++) {
            expectedAmount += ticketProducts.get(i).getPrice() * items.get(i).quantity();
        }
        return expectedAmount;
    }

    private Payment savePaymentWithTickets(Payment payment, PortOnePaymentResponse portOneResponse,
                                           List<PaymentReqDTO.TicketPurchaseItem> items,
                                           List<TicketProduct> ticketProducts, Member member) {
        if (portOneResponse != null) {
            Transaction transaction = PaymentConverter.toTransaction(portOneResponse, payment);
            attachPaymentDetail(transaction, portOneResponse.method());
            payment.addTransaction(transaction);
        }
        paymentRepository.save(payment);

        int totalCredits = 0;
        for (int i = 0; i < items.size(); i++) {
            PaymentReqDTO.TicketPurchaseItem item = items.get(i);
            TicketProduct product = ticketProducts.get(i);

            PaymentTicket paymentTicket = PaymentTicket.builder()
                    .payment(payment)
                    .ticketProduct(product)
                    .quantity(item.quantity())
                    .unitPrice(product.getPrice())
                    .unitCreditAmount(product.getCreditAmount())
                    .build();
            paymentTicketRepository.save(paymentTicket);
            payment.addPaymentTicket(paymentTicket);

            totalCredits += product.getCreditAmount() * item.quantity();
        }

        grantCredits(member, totalCredits, payment.getAmount() > 0);
        return payment;
    }

    private void ensureCreditRowExists(Member member) {
        if (memberReportCreditRepository.findByMember(member).isEmpty()) {
            try {
                memberReportCreditRepository.saveAndFlush(MemberReportCredit.of(member, 0));
            } catch (DataIntegrityViolationException ignored) {
                // 동시 요청으로 이미 생성됨 — 무시
            }
        }
    }

    // 0원 결제는 쿠폰으로만 받은 것이라 환불 대상이 아니므로 무상분으로 지급한다.
    private void grantCredits(Member member, int amount, boolean paid) {
        int updated = paid
                ? memberReportCreditRepository.addPaidCreditsByMember(member, amount)
                : memberReportCreditRepository.addFreeCreditsByMember(member, amount);
        if (updated == 0) {
            throw new PaymentException(PaymentErrorReason.CREDIT_UPDATE_FAILED);
        }
    }

    // customData가 없거나 파싱 실패, clerkId 불일치 시 모두 거부한다. 통과시키면 남의 결제 건을 가로챌 수 있다.
    private void verifyPaymentOwner(PortOnePaymentResponse portOneResponse, Member member) {
        if (portOneResponse.customData() == null) {
            throw new PaymentException(PaymentErrorReason.PAYMENT_OWNER_MISMATCH);
        }
        PaymentReqDTO.WebhookCustomDataDTO customData;
        try {
            customData = parseCustomData(portOneResponse.customData());
        } catch (Exception e) {
            log.warn("customData 파싱 실패 - paymentId: {}", portOneResponse.transactionId());
            throw new PaymentException(PaymentErrorReason.PAYMENT_OWNER_MISMATCH);
        }
        String clerkId = customData.clerkId();
        if (clerkId == null || !clerkId.equals(member.getClerkId())) {
            throw new PaymentException(PaymentErrorReason.PAYMENT_OWNER_MISMATCH);
        }
    }

    private void attachPaymentDetail(Transaction transaction, PortOnePaymentResponse.MethodDetail method) {
        if (method == null) return;

        PaymentMethod paymentMethod;
        try {
            paymentMethod = PaymentMethod.fromPortOneType(method.type());
        } catch (IllegalArgumentException e) {
            throw new PaymentException(PaymentErrorReason.UNSUPPORTED_PAYMENT_METHOD);
        }

        if (paymentMethod == PaymentMethod.CARD) {
            transaction.addCardDetail(PaymentConverter.toCardDetail(method));
        } else if (paymentMethod == PaymentMethod.EASY_PAY) {
            transaction.addEasyPayDetail(PaymentConverter.toEasyPayDetail(method));
        }
    }
}
