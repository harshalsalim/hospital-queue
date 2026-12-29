package com.hospitalqueue.pharmacy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.consultation.dto.PrescriptionItemResponse;
import com.hospitalqueue.consultation.dto.PrescriptionResponse;
import com.hospitalqueue.consultation.service.PrescriptionService;
import com.hospitalqueue.patient.service.PatientService;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse.OrderItem;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderSummaryResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.entity.PharmacyOrder;
import com.hospitalqueue.pharmacy.entity.PharmacyOrderItem;
import com.hospitalqueue.pharmacy.repository.PharmacyOrderItemRepository;
import com.hospitalqueue.pharmacy.repository.PharmacyOrderRepository;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService.CreateResult;

/**
 * Unit tests for {@link PharmacyOrderService}: repositories and other modules' services are faked; a real TransactionTemplate
 * runs on a fake transaction manager so rollbacks can be checked. The database guarantees (one open order per prescription,
 * no orphan lines) are proven against a real database in PharmacyOrderIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class PharmacyOrderServiceTest {

    private static final UUID PATIENT_ID = UUID.randomUUID();
    private static final UUID PRESCRIPTION_ID = UUID.randomUUID();
    private static final UUID HOSPITAL_ID = UUID.randomUUID();
    private static final UUID PHARMACY_ID = UUID.randomUUID();
    private static final UUID OTHER_PHARMACY_ID = UUID.randomUUID();
    private static final UUID ORDER_ID = UUID.randomUUID();
    private static final UUID FIRST_MEDICINE_ID = UUID.randomUUID();
    private static final UUID SECOND_MEDICINE_ID = UUID.randomUUID();

    @Mock
    private PharmacyOrderRepository orderRepository;

    @Mock
    private PharmacyOrderItemRepository itemRepository;

    @Mock
    private PrescriptionService prescriptionService;

    @Mock
    private PharmacyService pharmacyService;

    @Mock
    private PatientService patientService;

    @Mock
    private PlatformTransactionManager transactionManager;

    private PharmacyOrderService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new PharmacyOrderService(orderRepository, itemRepository, prescriptionService, pharmacyService,
                patientService, new TransactionTemplate(transactionManager));
    }

    // ---- helpers ----

    private static List<PrescriptionItemResponse> twoMedicines() {
        return List.of(
                new PrescriptionItemResponse(FIRST_MEDICINE_ID, "Paracetamol 500mg", "1 tablet twice a day", 5, 10),
                new PrescriptionItemResponse(SECOND_MEDICINE_ID, "Cetirizine 10mg", "1 tablet at night", 3, 3));
    }

    private static PrescriptionResponse prescription(UUID patientId, List<PrescriptionItemResponse> items) {
        return new PrescriptionResponse(PRESCRIPTION_ID, UUID.randomUUID(), HOSPITAL_ID, patientId, UUID.randomUUID(),
                "Kerala Medical Council", "KMC12345", "therapy advice that must not leak", "lab tests that must not leak",
                items, Instant.parse("2026-11-12T05:00:00Z"));
    }

    private static PharmacyResponse pharmacy(UUID id, UUID hospitalId, boolean inHouse) {
        return new PharmacyResponse(id, hospitalId, "Some Pharmacy", inHouse, Instant.parse("2026-11-01T00:00:00Z"));
    }

    private static PharmacyOrder storedOrder(UUID id, UUID pharmacyId, OrderStatus status) {
        PharmacyOrder order = new PharmacyOrder(HOSPITAL_ID, PATIENT_ID, PRESCRIPTION_ID, pharmacyId);
        ReflectionTestUtils.setField(order, "id", id);
        ReflectionTestUtils.setField(order, "status", status);
        ReflectionTestUtils.setField(order, "chosenAt", Instant.parse("2026-11-12T06:00:00Z"));
        return order;
    }

    private static PharmacyOrderItem storedLine(UUID orderId, UUID prescriptionItemId, int requested, Integer available) {
        PharmacyOrderItem line = new PharmacyOrderItem(orderId, prescriptionItemId, requested);
        ReflectionTestUtils.setField(line, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(line, "quantityAvailable", available);
        return line;
    }

    private void readyToSave() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(PharmacyOrder.class))).thenAnswer(invocation -> {
            PharmacyOrder saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", ORDER_ID);
            ReflectionTestUtils.setField(saved, "chosenAt", Instant.parse("2026-11-12T06:00:00Z"));
            return saved;
        });
        when(itemRepository.saveAll(anyIterable())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    // ---- create: success ----

    @Test
    @SuppressWarnings("unchecked")
    void create_savesTheOrderWithOneLinePerMedicineAndReturnsTheMedicinesInTheDoctorsOrder() {
        readyToSave();

        CreateResult result = service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID);

        assertThat(result.created()).isTrue();
        PharmacyOrderResponse order = result.order();
        assertThat(order.id()).isEqualTo(ORDER_ID);
        assertThat(order.status()).isEqualTo(OrderStatus.SENT);
        assertThat(order.patientId()).isEqualTo(PATIENT_ID);
        assertThat(order.hospitalId()).isEqualTo(HOSPITAL_ID);
        assertThat(order.pharmacyId()).isEqualTo(PHARMACY_ID);
        assertThat(order.doctorRegistrationNumber()).isEqualTo("KMC12345");
        assertThat(order.items()).extracting(OrderItem::medicineName).containsExactly("Paracetamol 500mg", "Cetirizine 10mg");
        assertThat(order.items()).extracting(OrderItem::quantityRequested).containsExactly(10, 3);
        assertThat(order.items()).extracting(OrderItem::quantityAvailable).containsOnlyNulls();
        assertThat(order.toString()).doesNotContain("must not leak");

        ArgumentCaptor<PharmacyOrder> savedOrder = ArgumentCaptor.forClass(PharmacyOrder.class);
        verify(orderRepository).saveAndFlush(savedOrder.capture());
        assertThat(savedOrder.getValue().getHospitalId()).isEqualTo(HOSPITAL_ID);
        assertThat(savedOrder.getValue().getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(savedOrder.getValue().getPrescriptionId()).isEqualTo(PRESCRIPTION_ID);
        assertThat(savedOrder.getValue().getPharmacyId()).isEqualTo(PHARMACY_ID);

        ArgumentCaptor<Iterable<PharmacyOrderItem>> savedLines = ArgumentCaptor.forClass(Iterable.class);
        verify(itemRepository).saveAll(savedLines.capture());
        List<PharmacyOrderItem> lines = new ArrayList<>();
        savedLines.getValue().forEach(lines::add);
        assertThat(lines).extracting(PharmacyOrderItem::getPrescriptionItemId)
                .containsExactly(FIRST_MEDICINE_ID, SECOND_MEDICINE_ID);
        assertThat(lines).extracting(PharmacyOrderItem::getPharmacyOrderId).containsOnly(ORDER_ID);
        verify(transactionManager).commit(any());
    }

    @Test
    void create_aPharmacyOfTheSameHospitalIsAvailable() {
        readyToSave();
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, HOSPITAL_ID, true));

        assertThat(service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID).created()).isTrue();
    }

    // ---- create: refusals ----

    @Test
    void create_aPrescriptionOfAnotherPatientIsForbiddenAndNothingElseIsTouched() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(UUID.randomUUID(), twoMedicines()));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.FORBIDDEN, "PRESCRIPTION_NOT_YOURS"));

        verifyNoInteractions(pharmacyService, orderRepository, itemRepository);
    }

    @Test
    void create_aPrescriptionWithoutMedicinesCannotBeSent() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, List.of()));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "NOTHING_TO_DISPENSE"));

        verifyNoInteractions(pharmacyService, orderRepository);
    }

    @Test
    void create_unknownPrescriptionIsNotFoundAndNothingElseIsTouched() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenThrow(ApiException.notFound("Prescription", PRESCRIPTION_ID));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verifyNoInteractions(pharmacyService, orderRepository, itemRepository);
    }

    @Test
    void create_unknownPharmacyIsNotFoundAndNothingIsSaved() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenThrow(ApiException.notFound("Pharmacy", PHARMACY_ID));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verifyNoInteractions(orderRepository, itemRepository);
    }

    @Test
    void create_anInHousePharmacyOfAnotherHospitalIsNotAvailable() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, UUID.randomUUID(), true));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "PHARMACY_NOT_AVAILABLE"));

        verifyNoInteractions(orderRepository);
    }

    // ---- create: repeats and races ----

    @Test
    void create_sendingAgainToTheSamePharmacyReturnsTheExistingOrderWithoutSavingAnything() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.of(storedOrder(ORDER_ID, PHARMACY_ID, OrderStatus.ACCEPTED)));
        when(itemRepository.findByPharmacyOrderIdIn(List.of(ORDER_ID))).thenReturn(List.of(
                storedLine(ORDER_ID, FIRST_MEDICINE_ID, 10, 10), storedLine(ORDER_ID, SECOND_MEDICINE_ID, 3, 3)));

        CreateResult result = service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID);

        assertThat(result.created()).isFalse();
        assertThat(result.order().id()).isEqualTo(ORDER_ID);
        assertThat(result.order().status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(result.order().items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 3);
        verify(orderRepository, never()).saveAndFlush(any(PharmacyOrder.class));
    }

    @Test
    void create_aPrescriptionThatIsWithAnotherPharmacyCannotBeSentToThisOne() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.of(storedOrder(ORDER_ID, OTHER_PHARMACY_ID, OrderStatus.SENT)));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "PRESCRIPTION_ALREADY_SENT"));

        verify(orderRepository, never()).saveAndFlush(any(PharmacyOrder.class));
    }

    @Test
    void create_aSimultaneousRequestToTheSamePharmacyThatLostTheRaceGetsTheWinnersOrder() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.empty(), Optional.of(storedOrder(ORDER_ID, PHARMACY_ID, OrderStatus.SENT)));
        when(orderRepository.saveAndFlush(any(PharmacyOrder.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(itemRepository.findByPharmacyOrderIdIn(List.of(ORDER_ID))).thenReturn(List.of(
                storedLine(ORDER_ID, FIRST_MEDICINE_ID, 10, null), storedLine(ORDER_ID, SECOND_MEDICINE_ID, 3, null)));

        CreateResult result = service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID);

        assertThat(result.created()).isFalse();
        assertThat(result.order().id()).isEqualTo(ORDER_ID);
        verify(transactionManager).rollback(any());
    }

    @Test
    void create_aSimultaneousRequestToAnotherPharmacyThatLostTheRaceIsToldThePrescriptionIsAlreadySent() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.empty(), Optional.of(storedOrder(ORDER_ID, OTHER_PHARMACY_ID, OrderStatus.SENT)));
        when(orderRepository.saveAndFlush(any(PharmacyOrder.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "PRESCRIPTION_ALREADY_SENT"));
    }

    @Test
    void create_aDatabaseConflictWithNoWinnerIsRethrown() {
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(PHARMACY_ID, null, false));
        when(orderRepository.findFirstByPrescriptionIdAndStatusNot(PRESCRIPTION_ID, OrderStatus.REJECTED))
                .thenReturn(Optional.empty(), Optional.empty());
        when(orderRepository.saveAndFlush(any(PharmacyOrder.class)))
                .thenThrow(new DataIntegrityViolationException("foreign key violation"));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void create_ifSavingTheLinesFailsEverythingIsRolledBack() {
        readyToSave();
        when(itemRepository.saveAll(anyIterable())).thenThrow(new IllegalStateException("database is down"));

        assertThatThrownBy(() -> service.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .isInstanceOf(IllegalStateException.class);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    // ---- get ----

    @Test
    void get_combinesTheOrderLinesWithThePrescriptionsMedicineText() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(ORDER_ID, PHARMACY_ID, OrderStatus.PARTIAL)));
        when(itemRepository.findByPharmacyOrderIdIn(List.of(ORDER_ID))).thenReturn(List.of(
                storedLine(ORDER_ID, SECOND_MEDICINE_ID, 3, 0), storedLine(ORDER_ID, FIRST_MEDICINE_ID, 10, 10)));
        when(prescriptionService.get(PRESCRIPTION_ID)).thenReturn(prescription(PATIENT_ID, twoMedicines()));

        PharmacyOrderResponse order = service.get(ORDER_ID);

        assertThat(order.status()).isEqualTo(OrderStatus.PARTIAL);
        assertThat(order.items()).extracting(OrderItem::medicineName).containsExactly("Paracetamol 500mg", "Cetirizine 10mg");
        assertThat(order.items()).extracting(OrderItem::quantityAvailable).containsExactly(10, 0);
        assertThat(order.prescribedAt()).isEqualTo(Instant.parse("2026-11-12T05:00:00Z"));
    }

    @Test
    void get_unknownOrderThrowsNotFound() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(ORDER_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));
    }

    // ---- lists ----

    @Test
    void listForPatient_unknownPatientThrowsNotFound() {
        when(patientService.exists(PATIENT_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.listForPatient(PATIENT_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verifyNoInteractions(orderRepository, itemRepository);
    }

    @Test
    void listForPatient_withNoOrdersReturnsAnEmptyListWithoutALineQuery() {
        when(patientService.exists(PATIENT_ID)).thenReturn(true);
        when(orderRepository.findTop50ByPatientIdOrderByCreatedAtDesc(PATIENT_ID)).thenReturn(List.of());

        assertThat(service.listForPatient(PATIENT_ID)).isEmpty();

        verify(itemRepository, never()).findByPharmacyOrderIdIn(anyCollection());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listForPatient_countsLinesForAllOrdersWithOneQuery() {
        UUID newerId = UUID.randomUUID();
        UUID olderId = UUID.randomUUID();
        when(patientService.exists(PATIENT_ID)).thenReturn(true);
        when(orderRepository.findTop50ByPatientIdOrderByCreatedAtDesc(PATIENT_ID)).thenReturn(List.of(
                storedOrder(newerId, PHARMACY_ID, OrderStatus.READY), storedOrder(olderId, OTHER_PHARMACY_ID, OrderStatus.REJECTED)));
        when(itemRepository.findByPharmacyOrderIdIn(anyCollection())).thenReturn(List.of(
                storedLine(newerId, FIRST_MEDICINE_ID, 10, 10), storedLine(newerId, SECOND_MEDICINE_ID, 3, 3),
                storedLine(olderId, FIRST_MEDICINE_ID, 10, 0)));

        List<PharmacyOrderSummaryResponse> result = service.listForPatient(PATIENT_ID);

        assertThat(result).extracting(PharmacyOrderSummaryResponse::id).containsExactly(newerId, olderId);
        assertThat(result).extracting(PharmacyOrderSummaryResponse::itemCount).containsExactly(2, 1);
        assertThat(result).extracting(PharmacyOrderSummaryResponse::status).containsExactly(OrderStatus.READY, OrderStatus.REJECTED);
        ArgumentCaptor<Collection<UUID>> requestedIds = ArgumentCaptor.forClass(Collection.class);
        verify(itemRepository).findByPharmacyOrderIdIn(requestedIds.capture());
        assertThat(requestedIds.getValue()).containsExactlyInAnyOrder(newerId, olderId);
    }

    @Test
    void listForPharmacy_unknownPharmacyThrowsNotFound() {
        when(pharmacyService.exists(PHARMACY_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.listForPharmacy(PHARMACY_ID, null, 0, 20))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verifyNoInteractions(orderRepository);
    }

    @Test
    void listForPharmacy_withoutAStatusReturnsAllOrdersNewestFirstWithPageDetails() {
        when(pharmacyService.exists(PHARMACY_ID)).thenReturn(true);
        Page<PharmacyOrder> page = new PageImpl<>(List.of(storedOrder(ORDER_ID, PHARMACY_ID, OrderStatus.SENT)), PageRequest.of(1, 5), 11);
        when(orderRepository.findByPharmacyId(eq(PHARMACY_ID), any(Pageable.class))).thenReturn(page);
        when(itemRepository.findByPharmacyOrderIdIn(anyCollection()))
                .thenReturn(List.of(storedLine(ORDER_ID, FIRST_MEDICINE_ID, 10, null)));

        PageResponse<PharmacyOrderSummaryResponse> result = service.listForPharmacy(PHARMACY_ID, null, 1, 5);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(orderRepository).findByPharmacyId(eq(PHARMACY_ID), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(5);
        assertThat(pageable.getValue().getSort().getOrderFor("createdAt")).isNotNull();
        assertThat(pageable.getValue().getSort().getOrderFor("createdAt").isDescending()).isTrue();
        assertThat(result.content()).extracting(PharmacyOrderSummaryResponse::itemCount).containsExactly(1);
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalElements()).isEqualTo(11);
        assertThat(result.totalPages()).isEqualTo(3);
        verify(orderRepository, never()).findByPharmacyIdAndStatus(any(UUID.class), any(OrderStatus.class), any(Pageable.class));
    }

    @Test
    void listForPharmacy_withAStatusFiltersByIt() {
        when(pharmacyService.exists(PHARMACY_ID)).thenReturn(true);
        when(orderRepository.findByPharmacyIdAndStatus(eq(PHARMACY_ID), eq(OrderStatus.READY), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        PageResponse<PharmacyOrderSummaryResponse> result = service.listForPharmacy(PHARMACY_ID, OrderStatus.READY, 0, 20);

        assertThat(result.content()).isEmpty();
        verify(orderRepository).findByPharmacyIdAndStatus(eq(PHARMACY_ID), eq(OrderStatus.READY), any(Pageable.class));
        verify(orderRepository, never()).findByPharmacyId(any(UUID.class), any(Pageable.class));
    }
}
