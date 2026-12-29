package com.hospitalqueue.pharmacy.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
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

/**
 * Sending prescriptions to pharmacies and reading the resulting orders.
 *
 * <p><b>Sending</b> is the patient's consent for one pharmacy to see one prescription. The rules, in order: the prescription
 * must belong to the patient; it must have medicines; the pharmacy must be available for it (independent, or the
 * prescribing hospital's own); and it must not already be with a pharmacy. The order and one line per medicine are saved in
 * ONE transaction. Repeating the same request returns the existing order, and a prescription can be with only one pharmacy at
 * a time: the database enforces this, so two simultaneous requests cannot both succeed. A REJECTED order frees the
 * prescription for another pharmacy.
 *
 * <p>Orders hold health information: nothing here is cached, and no medicine is ever written to a log or an error message.
 * Lists carry no medicine names; opening one order shows them. Lists load their lines with one query (no N+1).
 */
@Service
public class PharmacyOrderService {

    /**
     * Outcome of sending a prescription.
     *
     * @param order   the order
     * @param created true when this request created it, false when the prescription was already with this pharmacy
     */
    public record CreateResult(PharmacyOrderResponse order, boolean created) {
    }

    private final PharmacyOrderRepository orderRepository;
    private final PharmacyOrderItemRepository itemRepository;
    private final PrescriptionService prescriptionService;
    private final PharmacyService pharmacyService;
    private final PatientService patientService;
    private final TransactionTemplate transactionTemplate;

    public PharmacyOrderService(PharmacyOrderRepository orderRepository,
                                PharmacyOrderItemRepository itemRepository,
                                PrescriptionService prescriptionService,
                                PharmacyService pharmacyService,
                                PatientService patientService,
                                TransactionTemplate transactionTemplate) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.prescriptionService = prescriptionService;
        this.pharmacyService = pharmacyService;
        this.patientService = patientService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Sends a prescription to the pharmacy the patient chose.
     *
     * @param patientId      the patient sending it
     * @param prescriptionId the prescription
     * @param pharmacyId     the chosen pharmacy
     * @return the order and whether it was newly created
     * @throws ApiException 404 unknown prescription or pharmacy; 403 {@code PRESCRIPTION_NOT_YOURS}; 400
     *                      {@code NOTHING_TO_DISPENSE}; 409 {@code PHARMACY_NOT_AVAILABLE} (another hospital's in-house
     *                      pharmacy) or {@code PRESCRIPTION_ALREADY_SENT} (it is with another pharmacy)
     */
    public CreateResult create(UUID patientId, UUID prescriptionId, UUID pharmacyId) {
        PrescriptionResponse prescription = prescriptionService.get(prescriptionId);
        if (!prescription.patientId().equals(patientId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PRESCRIPTION_NOT_YOURS",
                    "This prescription belongs to another patient");
        }
        if (prescription.items().isEmpty()) {
            throw ApiException.badRequest("NOTHING_TO_DISPENSE", "This prescription has no medicines to send to a pharmacy");
        }

        PharmacyResponse pharmacy = pharmacyService.get(pharmacyId);
        if (pharmacy.hospitalId() != null && !pharmacy.hospitalId().equals(prescription.hospitalId())) {
            throw ApiException.conflict("PHARMACY_NOT_AVAILABLE", "This pharmacy is not available for this prescription");
        }

        Optional<PharmacyOrder> current = orderRepository.findFirstByPrescriptionIdAndStatusNot(prescriptionId, OrderStatus.REJECTED);
        if (current.isPresent()) {
            return alreadySent(current.get(), pharmacyId, prescription);
        }

        try {
            PharmacyOrderResponse created = transactionTemplate.execute(status -> save(prescription, pharmacyId));
            return new CreateResult(created, true);
        } catch (DataIntegrityViolationException failure) {
            // A simultaneous request got there first; its order is the answer (or the conflict).
            Optional<PharmacyOrder> winner = orderRepository.findFirstByPrescriptionIdAndStatusNot(prescriptionId, OrderStatus.REJECTED);
            if (winner.isPresent()) {
                return alreadySent(winner.get(), pharmacyId, prescription);
            }
            throw failure;
        }
    }

    /**
     * Finds one order with its medicines.
     *
     * @param id order id
     * @return the order
     * @throws ApiException 404 when no order has this id
     */
    @Transactional(readOnly = true)
    public PharmacyOrderResponse get(UUID id) {
        PharmacyOrder order = orderRepository.findById(id).orElseThrow(() -> ApiException.notFound("Pharmacy order", id));
        List<PharmacyOrderItem> items = itemRepository.findByPharmacyOrderIdIn(List.of(id));
        return toResponse(order, items, prescriptionService.get(order.getPrescriptionId()));
    }

    /**
     * Lists a patient's 50 most recent orders, newest first, without medicine names.
     *
     * @param patientId the patient
     * @return the orders, possibly empty
     * @throws ApiException 404 when the patient does not exist
     */
    @Transactional(readOnly = true)
    public List<PharmacyOrderSummaryResponse> listForPatient(UUID patientId) {
        if (!patientService.exists(patientId)) {
            throw ApiException.notFound("Patient", patientId);
        }
        List<PharmacyOrder> orders = orderRepository.findTop50ByPatientIdOrderByCreatedAtDesc(patientId);
        return summaries(orders);
    }

    /**
     * Lists a pharmacy's orders, newest first, without medicine names.
     *
     * @param pharmacyId the pharmacy
     * @param status     only orders with this status, or null for all
     * @param page       zero-based page number
     * @param size       page size; the controller keeps it within the allowed range
     * @return the requested page
     * @throws ApiException 404 when the pharmacy does not exist
     */
    @Transactional(readOnly = true)
    public PageResponse<PharmacyOrderSummaryResponse> listForPharmacy(UUID pharmacyId, OrderStatus status, int page, int size) {
        if (!pharmacyService.exists(pharmacyId)) {
            throw ApiException.notFound("Pharmacy", pharmacyId);
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id")));
        Page<PharmacyOrder> result = status == null
                ? orderRepository.findByPharmacyId(pharmacyId, pageable)
                : orderRepository.findByPharmacyIdAndStatus(pharmacyId, status, pageable);
        return new PageResponse<>(summaries(result.getContent()), result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    private CreateResult alreadySent(PharmacyOrder existing, UUID requestedPharmacyId, PrescriptionResponse prescription) {
        if (!existing.getPharmacyId().equals(requestedPharmacyId)) {
            throw ApiException.conflict("PRESCRIPTION_ALREADY_SENT", "This prescription is already with another pharmacy");
        }
        List<PharmacyOrderItem> items = itemRepository.findByPharmacyOrderIdIn(List.of(existing.getId()));
        return new CreateResult(toResponse(existing, items, prescription), false);
    }

    private PharmacyOrderResponse save(PrescriptionResponse prescription, UUID pharmacyId) {
        PharmacyOrder order = orderRepository.saveAndFlush(new PharmacyOrder(
                prescription.hospitalId(), prescription.patientId(), prescription.id(), pharmacyId));
        List<PharmacyOrderItem> lines = prescription.items().stream()
                .map(item -> new PharmacyOrderItem(order.getId(), item.id(), item.quantity()))
                .toList();
        return toResponse(order, itemRepository.saveAll(lines), prescription);
    }

    /** Lists orders as summaries, counting each order's lines from ONE query for all orders. */
    private List<PharmacyOrderSummaryResponse> summaries(List<PharmacyOrder> orders) {
        if (orders.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = orders.stream().map(PharmacyOrder::getId).toList();
        Map<UUID, Long> counts = new HashMap<>(itemRepository.findByPharmacyOrderIdIn(ids).stream()
                .collect(Collectors.groupingBy(PharmacyOrderItem::getPharmacyOrderId, Collectors.counting())));
        return orders.stream()
                .map(order -> new PharmacyOrderSummaryResponse(order.getId(), order.getPrescriptionId(), order.getPharmacyId(),
                        order.getStatus(), counts.getOrDefault(order.getId(), 0L).intValue(), order.getChosenAt()))
                .toList();
    }

    /** Combines the order's lines with the prescription's medicine text, keeping the order the doctor wrote them in. */
    private PharmacyOrderResponse toResponse(PharmacyOrder order, List<PharmacyOrderItem> items, PrescriptionResponse prescription) {
        Map<UUID, PharmacyOrderItem> linesByPrescriptionItem = items.stream()
                .collect(Collectors.toMap(PharmacyOrderItem::getPrescriptionItemId, Function.identity()));
        List<OrderItem> lines = prescription.items().stream()
                .filter(item -> linesByPrescriptionItem.containsKey(item.id()))
                .map(item -> {
                    PharmacyOrderItem line = linesByPrescriptionItem.get(item.id());
                    return new OrderItem(line.getId(), item.id(), item.medicineName(), item.dosage(), item.durationDays(),
                            line.getQuantityRequested(), line.getQuantityAvailable());
                })
                .toList();
        return new PharmacyOrderResponse(order.getId(), order.getHospitalId(), order.getPatientId(), order.getPrescriptionId(),
                order.getPharmacyId(), order.getStatus(), order.getChosenAt(), prescription.doctorRegistrationCouncil(),
                prescription.doctorRegistrationNumber(), prescription.createdAt(), lines);
    }
}
