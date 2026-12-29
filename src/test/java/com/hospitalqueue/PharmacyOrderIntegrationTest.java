package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
import com.hospitalqueue.common.dto.PageResponse;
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
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse.OrderItem;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderSummaryResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService.CreateResult;
import com.hospitalqueue.pharmacy.service.PharmacyService;

/**
 * Sending prescriptions to pharmacies against a REAL PostgreSQL (Docker must be running): the order and one line per
 * medicine are created together, only the owner can send and only to an available pharmacy, repeating a request is safe,
 * and a prescription can never be with two pharmacies at once, however many requests race. A REJECTED order frees the
 * prescription again.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PharmacyOrderIntegrationTest {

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
    private JdbcClient jdbcClient;

    /** A patient with a prescription of two medicines, issued at a brand-new hospital. */
    private record Prescribed(UUID patientId, PrescriptionResponse prescription, UUID hospitalId) {
    }

    private Prescribed prescribe() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        HospitalResponse hospital = hospitalService.create(
                new CreateHospitalRequest("Order Hospital " + suffix, "Test address " + suffix));
        SpecialtyResponse specialty = specialtyService.create(new CreateSpecialtyRequest("Order Specialty " + suffix));
        DoctorResponse doctor = doctorService.create(hospital.id(),
                new CreateDoctorRequest(specialty.id(), "Dr. Order " + suffix, "Test Council", "ORD-" + suffix));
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
        return new Prescribed(patientId, prescription, hospital.id());
    }

    private PharmacyResponse independentPharmacy() {
        return pharmacyService.create(new CreatePharmacyRequest(null, "Independent " + UUID.randomUUID(), null));
    }

    private long count(String sql, UUID id) {
        return jdbcClient.sql(sql).param("id", id).query(Long.class).single();
    }

    private static String codeOf(Throwable failure) {
        return failure instanceof ApiException apiException ? apiException.getCode() : failure.getClass().getSimpleName();
    }

    @Test
    void anOrderIsCreatedWithOneLinePerMedicineAndReadBackWithTheMedicineText() {
        Prescribed prescribed = prescribe();
        PharmacyResponse pharmacy = independentPharmacy();

        CreateResult result = pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), pharmacy.id());

        assertThat(result.created()).isTrue();
        PharmacyOrderResponse order = result.order();
        assertThat(order.status()).isEqualTo(OrderStatus.SENT);
        assertThat(order.patientId()).isEqualTo(prescribed.patientId());
        assertThat(order.hospitalId()).isEqualTo(prescribed.hospitalId());
        assertThat(order.pharmacyId()).isEqualTo(pharmacy.id());
        assertThat(order.chosenAt()).isNotNull();
        assertThat(order.doctorRegistrationNumber()).isEqualTo(prescribed.prescription().doctorRegistrationNumber());
        assertThat(order.items()).extracting(OrderItem::medicineName).containsExactly("Paracetamol 500mg", "Cetirizine 10mg");
        assertThat(order.items()).extracting(OrderItem::dosage).containsExactly("1 tablet twice a day", "1 tablet at night");
        assertThat(order.items()).extracting(OrderItem::quantityRequested).containsExactly(10, 3);
        assertThat(order.items()).extracting(OrderItem::quantityAvailable).containsOnlyNulls();

        assertThat(count("SELECT count(*) FROM pharmacy_order_item WHERE pharmacy_order_id = :id", order.id())).isEqualTo(2);
        assertThat(jdbcClient.sql("SELECT patient_id FROM pharmacy_order WHERE id = :id").param("id", order.id())
                .query(UUID.class).single()).isEqualTo(prescribed.patientId());

        PharmacyOrderResponse read = pharmacyOrderService.get(order.id());
        assertThat(read.items()).extracting(OrderItem::medicineName).containsExactly("Paracetamol 500mg", "Cetirizine 10mg");
        assertThat(read.status()).isEqualTo(OrderStatus.SENT);
    }

    @Test
    void onlyTheOwnerCanSendAndOnlyToAnAvailablePharmacy() {
        Prescribed prescribed = prescribe();
        Prescribed someoneElse = prescribe();
        PharmacyResponse independent = independentPharmacy();
        PharmacyResponse inHouseOfAnotherHospital = pharmacyService.create(
                new CreatePharmacyRequest(someoneElse.hospitalId(), "Other in-house " + UUID.randomUUID(), true));
        PharmacyResponse inHouseOfThisHospital = pharmacyService.create(
                new CreatePharmacyRequest(prescribed.hospitalId(), "Own in-house " + UUID.randomUUID(), true));

        assertThatThrownBy(() -> pharmacyOrderService.create(someoneElse.patientId(), prescribed.prescription().id(), independent.id()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("PRESCRIPTION_NOT_YOURS"));
        assertThatThrownBy(() -> pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), inHouseOfAnotherHospital.id()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("PHARMACY_NOT_AVAILABLE"));
        assertThatThrownBy(() -> pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> pharmacyOrderService.create(prescribed.patientId(), UUID.randomUUID(), independent.id()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));

        assertThat(count("SELECT count(*) FROM pharmacy_order WHERE prescription_id = :id", prescribed.prescription().id())).isZero();
        assertThat(pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), inHouseOfThisHospital.id()).created())
                .isTrue();
    }

    @Test
    void sendingAgainToTheSamePharmacyIsSafeButToAnotherPharmacyIsRefused() {
        Prescribed prescribed = prescribe();
        PharmacyResponse first = independentPharmacy();
        PharmacyResponse second = independentPharmacy();

        CreateResult created = pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), first.id());
        CreateResult repeated = pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), first.id());

        assertThat(created.created()).isTrue();
        assertThat(repeated.created()).isFalse();
        assertThat(repeated.order().id()).isEqualTo(created.order().id());
        assertThat(repeated.order().items()).hasSize(2);
        assertThatThrownBy(() -> pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), second.id()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("PRESCRIPTION_ALREADY_SENT"));
        assertThat(count("SELECT count(*) FROM pharmacy_order WHERE prescription_id = :id", prescribed.prescription().id())).isEqualTo(1);
    }

    @Test
    void simultaneousRequestsToTheSamePharmacyCreateOneOrderWithItsLinesAndNoOrphans() throws Exception {
        Prescribed prescribed = prescribe();
        PharmacyResponse pharmacy = independentPharmacy();
        int attempts = 6;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<CreateResult>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), pharmacy.id());
            }));
        }
        go.countDown();

        Set<UUID> orderIds = new HashSet<>();
        long created = 0;
        for (Future<CreateResult> future : futures) {
            CreateResult result = future.get(60, TimeUnit.SECONDS);
            orderIds.add(result.order().id());
            if (result.created()) {
                created++;
            }
        }
        pool.shutdown();

        assertThat(orderIds).hasSize(1);
        assertThat(created).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM pharmacy_order WHERE prescription_id = :id", prescribed.prescription().id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM pharmacy_order_item i JOIN pharmacy_order o ON o.id = i.pharmacy_order_id "
                + "WHERE o.prescription_id = :id", prescribed.prescription().id())).isEqualTo(2);
    }

    @Test
    void simultaneousRequestsToDifferentPharmaciesLetExactlyOnePharmacyWin() throws Exception {
        Prescribed prescribed = prescribe();
        List<PharmacyResponse> pharmacies = List.of(independentPharmacy(), independentPharmacy());
        int attempts = 6;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            UUID pharmacyId = pharmacies.get(i % 2).id();
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    return "OK:" + pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), pharmacyId)
                            .order().pharmacyId();
                } catch (ApiException failure) {
                    return failure.getCode();
                }
            }));
        }
        go.countDown();

        Set<String> winners = new HashSet<>();
        List<String> refusals = new ArrayList<>();
        for (Future<String> future : futures) {
            String outcome = future.get(60, TimeUnit.SECONDS);
            if (outcome.startsWith("OK:")) {
                winners.add(outcome);
            } else {
                refusals.add(outcome);
            }
        }
        pool.shutdown();

        assertThat(winners).hasSize(1);
        assertThat(refusals).containsOnly("PRESCRIPTION_ALREADY_SENT");
        assertThat(count("SELECT count(*) FROM pharmacy_order WHERE prescription_id = :id", prescribed.prescription().id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM pharmacy_order_item i JOIN pharmacy_order o ON o.id = i.pharmacy_order_id "
                + "WHERE o.prescription_id = :id", prescribed.prescription().id())).isEqualTo(2);
    }

    @Test
    void aRejectedOrderFreesThePrescriptionForAnotherPharmacy() {
        Prescribed prescribed = prescribe();
        PharmacyResponse first = independentPharmacy();
        PharmacyResponse second = independentPharmacy();
        PharmacyOrderResponse firstOrder = pharmacyOrderService
                .create(prescribed.patientId(), prescribed.prescription().id(), first.id()).order();

        jdbcClient.sql("UPDATE pharmacy_order SET status = 'REJECTED' WHERE id = :id").param("id", firstOrder.id()).update();
        CreateResult resent = pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), second.id());

        assertThat(resent.created()).isTrue();
        assertThat(resent.order().id()).isNotEqualTo(firstOrder.id());
        assertThat(resent.order().pharmacyId()).isEqualTo(second.id());
        assertThat(count("SELECT count(*) FROM pharmacy_order WHERE prescription_id = :id", prescribed.prescription().id())).isEqualTo(2);
        assertThat(pharmacyOrderService.get(firstOrder.id()).status()).isEqualTo(OrderStatus.REJECTED);
        assertThatThrownBy(() -> pharmacyOrderService.create(prescribed.patientId(), prescribed.prescription().id(), first.id()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("PRESCRIPTION_ALREADY_SENT"));
    }

    @Test
    void thePatientAndThePharmacySeeTheirOrdersNewestFirstWithoutMedicineNames() throws Exception {
        PharmacyResponse pharmacy = independentPharmacy();
        Prescribed first = prescribe();
        UUID firstOrderId = pharmacyOrderService.create(first.patientId(), first.prescription().id(), pharmacy.id()).order().id();
        Thread.sleep(30);
        Prescribed second = prescribe();
        UUID secondOrderId = pharmacyOrderService.create(second.patientId(), second.prescription().id(), pharmacy.id()).order().id();
        Thread.sleep(30);
        Prescribed third = prescribe();
        UUID thirdOrderId = pharmacyOrderService.create(third.patientId(), third.prescription().id(), pharmacy.id()).order().id();
        jdbcClient.sql("UPDATE pharmacy_order SET status = 'REJECTED' WHERE id = :id").param("id", secondOrderId).update();

        List<PharmacyOrderSummaryResponse> forPatient = pharmacyOrderService.listForPatient(first.patientId());
        assertThat(forPatient).extracting(PharmacyOrderSummaryResponse::id).containsExactly(firstOrderId);
        assertThat(forPatient.get(0).itemCount()).isEqualTo(2);

        PageResponse<PharmacyOrderSummaryResponse> all = pharmacyOrderService.listForPharmacy(pharmacy.id(), null, 0, 20);
        assertThat(all.content()).extracting(PharmacyOrderSummaryResponse::id)
                .containsExactly(thirdOrderId, secondOrderId, firstOrderId);
        assertThat(all.totalElements()).isEqualTo(3);

        PageResponse<PharmacyOrderSummaryResponse> sent = pharmacyOrderService.listForPharmacy(pharmacy.id(), OrderStatus.SENT, 0, 20);
        assertThat(sent.content()).extracting(PharmacyOrderSummaryResponse::id).containsExactly(thirdOrderId, firstOrderId);
        PageResponse<PharmacyOrderSummaryResponse> rejected = pharmacyOrderService.listForPharmacy(pharmacy.id(), OrderStatus.REJECTED, 0, 20);
        assertThat(rejected.content()).extracting(PharmacyOrderSummaryResponse::id).containsExactly(secondOrderId);

        PageResponse<PharmacyOrderSummaryResponse> firstPage = pharmacyOrderService.listForPharmacy(pharmacy.id(), null, 0, 2);
        assertThat(firstPage.content()).hasSize(2);
        assertThat(firstPage.totalPages()).isEqualTo(2);
    }

    @Test
    void unknownOrdersPatientsAndPharmaciesAreNotFound() {
        assertThatThrownBy(() -> pharmacyOrderService.get(UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> pharmacyOrderService.listForPatient(UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> pharmacyOrderService.listForPharmacy(UUID.randomUUID(), null, 0, 20))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
    }
}
