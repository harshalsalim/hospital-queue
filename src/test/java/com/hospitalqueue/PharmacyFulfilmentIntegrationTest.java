package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.hospitalqueue.admin.dto.CreateHospitalRequest;
import com.hospitalqueue.admin.dto.CreateSpecialtyRequest;
import com.hospitalqueue.admin.dto.HospitalResponse;
import com.hospitalqueue.admin.dto.SpecialtyResponse;
import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.admin.service.SpecialtyService;
import com.hospitalqueue.common.config.ClockConfig;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.consultation.dto.ConsultationResponse;
import com.hospitalqueue.consultation.dto.IssuePrescriptionRequest;
import com.hospitalqueue.consultation.dto.PrescriptionItemRequest;
import com.hospitalqueue.consultation.dto.PrescriptionResponse;
import com.hospitalqueue.consultation.service.ConsultationService;
import com.hospitalqueue.consultation.service.PrescriptionService;
import com.hospitalqueue.doctor.dto.CreateDoctorRequest;
import com.hospitalqueue.doctor.dto.CreateSlotRequest;
import com.hospitalqueue.doctor.dto.DoctorResponse;
import com.hospitalqueue.doctor.dto.SlotResponse;
import com.hospitalqueue.doctor.service.DoctorService;
import com.hospitalqueue.doctor.service.SlotService;
import com.hospitalqueue.patient.dto.RegisterPatientRequest;
import com.hospitalqueue.patient.dto.TokenResponse;
import com.hospitalqueue.patient.service.PatientService;
import com.hospitalqueue.patient.service.QueueService;
import com.hospitalqueue.patient.service.TokenService;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.ItemAnswerRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse.OrderItem;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderSummaryResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.service.PharmacyFulfilmentService;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService;
import com.hospitalqueue.pharmacy.service.PharmacyService;

/**
 * What happens after a prescription is sent, against a REAL PostgreSQL (Docker must be running): the pharmacy's answer
 * (accepted, partial, rejected), the patient accepting or declining, and preparing, ready and collected. It proves the
 * order of steps cannot be broken, every step is safe to repeat, an invalid answer changes nothing, and two conflicting
 * answers racing each other can never leave a mixed state.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PharmacyFulfilmentIntegrationTest {

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private SpecialtyService specialtyService;

    @Autowired
    private DoctorService doctorService;

    @Autowired
    private SlotService slotService;

    @Autowired
    private PatientService patientService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private QueueService queueService;

    @Autowired
    private ConsultationService consultationService;

    @Autowired
    private PrescriptionService prescriptionService;

    @Autowired
    private PharmacyService pharmacyService;

    @Autowired
    private PharmacyOrderService pharmacyOrderService;

    @Autowired
    private PharmacyFulfilmentService fulfilmentService;

    @Autowired
    private JdbcClient jdbcClient;

    /** A patient with a prescription of two medicines (10 and 3 units), issued at a brand-new hospital. */
    private record Prescribed(UUID patientId, PrescriptionResponse prescription) {
    }

    private Prescribed prescribe() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        HospitalResponse hospital = hospitalService.create(
                new CreateHospitalRequest("Fulfilment Hospital " + suffix, "Test address " + suffix));
        SpecialtyResponse specialty = specialtyService.create(new CreateSpecialtyRequest("Fulfilment Specialty " + suffix));
        DoctorResponse doctor = doctorService.create(hospital.id(),
                new CreateDoctorRequest(specialty.id(), "Dr. Fulfil " + suffix, "Test Council", "FUL-" + suffix));
        LocalDate date = LocalDate.now(ClockConfig.BUSINESS_ZONE).plusDays(1);
        SlotResponse slot = slotService.create(doctor.id(),
                new CreateSlotRequest(date, LocalTime.of(9, 0), LocalTime.of(12, 0), 5));

        long number = ThreadLocalRandom.current().nextLong(0, 900_000_000L);
        UUID patientId = patientService.register(new RegisterPatientRequest(String.format("9%09d", number), null)).id();
        TokenResponse token = tokenService.book(patientId, slot.id()).token();
        queueService.checkIn(token.id());
        queueService.callNext(slot.id());
        ConsultationResponse consultation = consultationService.start(token.id(), null).consultation();
        PrescriptionResponse prescription = prescriptionService.issue(consultation.id(), new IssuePrescriptionRequest(
                null, null, List.of(
                        new PrescriptionItemRequest("Paracetamol 500mg", "1 tablet twice a day", 5, 10),
                        new PrescriptionItemRequest("Cetirizine 10mg", "1 tablet at night", 3, 3))));
        return new Prescribed(patientId, prescription);
    }

    private PharmacyResponse independentPharmacy() {
        return pharmacyService.create(new CreatePharmacyRequest(null, "Independent " + UUID.randomUUID(), null));
    }

    /** A prescription sent to a fresh pharmacy: returns the SENT order. */
    private record Sent(Prescribed prescribed, PharmacyResponse pharmacy, PharmacyOrderResponse order) {
    }

    private Sent send() {
        Prescribed prescribed = prescribe();
        PharmacyResponse pharmacy = independentPharmacy();
        PharmacyOrderResponse order = pharmacyOrderService
                .create(prescribed.patientId(), prescribed.prescription().id(), pharmacy.id()).order();
        return new Sent(prescribed, pharmacy, order);
    }

    /** One answer per line of the order, in the order the doctor wrote them: the first line gets {@code first}, the second {@code second}. */
    private static List<ItemAnswerRequest> answers(PharmacyOrderResponse order, int first, int second) {
        List<OrderItem> items = order.items();
        return List.of(new ItemAnswerRequest(items.get(0).id(), first), new ItemAnswerRequest(items.get(1).id(), second));
    }

    private long answeredLines(UUID orderId) {
        return jdbcClient.sql("SELECT count(*) FROM pharmacy_order_item WHERE pharmacy_order_id = :id AND quantity_available IS NOT NULL")
                .param("id", orderId).query(Long.class).single();
    }

    private static String codeOf(Throwable failure) {
        return failure instanceof ApiException apiException ? apiException.getCode() : failure.getClass().getSimpleName();
    }

    @Test
    void anOrderGoesFromSentToCollectedAndEveryStepIsSafeToRepeat() {
        Sent sent = send();
        UUID orderId = sent.order().id();

        PharmacyOrderResponse accepted = fulfilmentService.respond(orderId, answers(sent.order(), 10, 3));
        assertThat(accepted.status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(accepted.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 3);

        assertThat(fulfilmentService.startPreparing(orderId).status()).isEqualTo(OrderStatus.PREPARING);
        assertThat(fulfilmentService.startPreparing(orderId).status()).isEqualTo(OrderStatus.PREPARING);
        assertThat(fulfilmentService.markReady(orderId).status()).isEqualTo(OrderStatus.READY);
        assertThat(fulfilmentService.markReady(orderId).status()).isEqualTo(OrderStatus.READY);
        assertThat(pharmacyOrderService.listForPharmacy(sent.pharmacy().id(), OrderStatus.READY, 0, 20).content())
                .extracting(PharmacyOrderSummaryResponse::id).containsExactly(orderId);
        assertThat(fulfilmentService.markCollected(orderId).status()).isEqualTo(OrderStatus.COLLECTED);
        assertThat(fulfilmentService.markCollected(orderId).status()).isEqualTo(OrderStatus.COLLECTED);
        assertThat(pharmacyOrderService.get(orderId).status()).isEqualTo(OrderStatus.COLLECTED);
    }

    @Test
    void stepsCannotBeSkippedOrDoneOutOfOrder() {
        Sent sent = send();
        UUID orderId = sent.order().id();

        assertThatThrownBy(() -> fulfilmentService.startPreparing(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        assertThatThrownBy(() -> fulfilmentService.markReady(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        assertThatThrownBy(() -> fulfilmentService.markCollected(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));

        fulfilmentService.respond(orderId, answers(sent.order(), 10, 3));

        assertThatThrownBy(() -> fulfilmentService.markReady(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        fulfilmentService.startPreparing(orderId);
        assertThatThrownBy(() -> fulfilmentService.markCollected(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        assertThatThrownBy(() -> fulfilmentService.startPreparing(UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
        assertThat(pharmacyOrderService.get(orderId).status()).isEqualTo(OrderStatus.PREPARING);
    }

    @Test
    void aPartialOrderWaitsForThePatientsAcceptanceBeforeItCanBePrepared() {
        Sent sent = send();
        UUID orderId = sent.order().id();
        UUID patientId = sent.prescribed().patientId();

        PharmacyOrderResponse partial = fulfilmentService.respond(orderId, answers(sent.order(), 10, 0));
        assertThat(partial.status()).isEqualTo(OrderStatus.PARTIAL);
        assertThat(partial.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 0);

        assertThatThrownBy(() -> fulfilmentService.startPreparing(orderId))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        assertThatThrownBy(() -> fulfilmentService.acceptPartial(orderId, UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("ORDER_NOT_YOURS"));

        assertThat(fulfilmentService.acceptPartial(orderId, patientId).status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(fulfilmentService.acceptPartial(orderId, patientId).status()).isEqualTo(OrderStatus.ACCEPTED);
        PharmacyOrderResponse preparing = fulfilmentService.startPreparing(orderId);
        assertThat(preparing.status()).isEqualTo(OrderStatus.PREPARING);
        assertThat(preparing.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 0);
    }

    @Test
    void aPharmacyThatHasNothingRejectsTheOrderAndThePrescriptionCanGoElsewhere() {
        Sent sent = send();
        PharmacyResponse another = independentPharmacy();

        PharmacyOrderResponse rejected = fulfilmentService.respond(sent.order().id(), answers(sent.order(), 0, 0));

        assertThat(rejected.status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(pharmacyOrderService.create(sent.prescribed().patientId(), sent.prescribed().prescription().id(), another.id())
                .created()).isTrue();
    }

    @Test
    void thePatientCanDeclineBeforePreparationStartsAndThePrescriptionIsFreedButNotAfterwards() {
        Sent declinedFromSent = send();
        UUID patientId = declinedFromSent.prescribed().patientId();

        assertThatThrownBy(() -> fulfilmentService.decline(declinedFromSent.order().id(), UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("ORDER_NOT_YOURS"));
        assertThat(fulfilmentService.decline(declinedFromSent.order().id(), patientId).status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(fulfilmentService.decline(declinedFromSent.order().id(), patientId).status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(pharmacyOrderService.create(patientId, declinedFromSent.prescribed().prescription().id(),
                independentPharmacy().id()).created()).isTrue();

        Sent declinedFromAccepted = send();
        fulfilmentService.respond(declinedFromAccepted.order().id(), answers(declinedFromAccepted.order(), 10, 3));
        assertThat(fulfilmentService.decline(declinedFromAccepted.order().id(), declinedFromAccepted.prescribed().patientId()).status())
                .isEqualTo(OrderStatus.REJECTED);

        Sent beingPrepared = send();
        fulfilmentService.respond(beingPrepared.order().id(), answers(beingPrepared.order(), 10, 3));
        fulfilmentService.startPreparing(beingPrepared.order().id());
        assertThatThrownBy(() -> fulfilmentService.decline(beingPrepared.order().id(), beingPrepared.prescribed().patientId()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_ORDER_STATE"));
        assertThat(pharmacyOrderService.get(beingPrepared.order().id()).status()).isEqualTo(OrderStatus.PREPARING);
    }

    @Test
    void anInvalidAnswerChangesNothing() {
        Sent sent = send();
        UUID orderId = sent.order().id();
        List<OrderItem> items = sent.order().items();

        assertThatThrownBy(() -> fulfilmentService.respond(orderId, List.of(new ItemAnswerRequest(items.get(0).id(), 10))))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INCOMPLETE_ANSWER"));
        assertThatThrownBy(() -> fulfilmentService.respond(orderId,
                List.of(new ItemAnswerRequest(items.get(0).id(), 10), new ItemAnswerRequest(UUID.randomUUID(), 3))))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("UNKNOWN_ORDER_ITEM"));
        assertThatThrownBy(() -> fulfilmentService.respond(orderId,
                List.of(new ItemAnswerRequest(items.get(0).id(), 10), new ItemAnswerRequest(items.get(0).id(), 10))))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("DUPLICATE_ORDER_ITEM"));
        assertThatThrownBy(() -> fulfilmentService.respond(orderId, answers(sent.order(), 11, 3)))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_QUANTITY"));

        assertThat(pharmacyOrderService.get(orderId).status()).isEqualTo(OrderStatus.SENT);
        assertThat(answeredLines(orderId)).isZero();
    }

    @Test
    void anOrderCanOnlyBeAnsweredOnce() {
        Sent sent = send();
        UUID orderId = sent.order().id();
        fulfilmentService.respond(orderId, answers(sent.order(), 10, 0));

        assertThatThrownBy(() -> fulfilmentService.respond(orderId, answers(sent.order(), 10, 3)))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("ORDER_ALREADY_ANSWERED"));

        PharmacyOrderResponse unchanged = pharmacyOrderService.get(orderId);
        assertThat(unchanged.status()).isEqualTo(OrderStatus.PARTIAL);
        assertThat(unchanged.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 0);
    }

    @Test
    void conflictingAnswersAtTheSameMomentNeverLeaveAMixedState() throws Exception {
        Sent sent = send();
        UUID orderId = sent.order().id();
        int attempts = 6;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            List<ItemAnswerRequest> answer = i % 2 == 0 ? answers(sent.order(), 10, 3) : answers(sent.order(), 0, 0);
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    return "ANSWERED:" + fulfilmentService.respond(orderId, answer).status();
                } catch (ApiException failure) {
                    return failure.getCode();
                }
            }));
        }
        go.countDown();

        List<String> outcomes = new ArrayList<>();
        for (Future<String> future : futures) {
            outcomes.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertThat(outcomes.stream().filter(outcome -> outcome.startsWith("ANSWERED:")).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(outcome -> !outcome.startsWith("ANSWERED:"))).containsOnly("ORDER_ALREADY_ANSWERED");

        PharmacyOrderResponse finalOrder = pharmacyOrderService.get(orderId);
        assertThat(finalOrder.status()).isIn(OrderStatus.ACCEPTED, OrderStatus.REJECTED);
        if (finalOrder.status() == OrderStatus.ACCEPTED) {
            assertThat(finalOrder.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 3);
        } else {
            assertThat(finalOrder.items()).extracting(OrderItem::quantityAvailable).containsExactly(0, 0);
        }
    }
}
