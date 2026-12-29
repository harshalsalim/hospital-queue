package com.hospitalqueue.pharmacy.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyOrderRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderSummaryResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService.CreateResult;

import jakarta.validation.Valid;

/**
 * Pharmacy order endpoints. TEMPORARY: open until the authentication stage, when sending will use the logged-in patient,
 * a patient will see only their own orders, and a pharmacy only the orders sent to it (with every read audit-logged).
 */
@RestController
@RequestMapping("/api")
public class PharmacyOrderController {

    /** Largest page size a caller can request. */
    static final int MAX_PAGE_SIZE = 100;

    private final PharmacyOrderService pharmacyOrderService;

    public PharmacyOrderController(PharmacyOrderService pharmacyOrderService) {
        this.pharmacyOrderService = pharmacyOrderService;
    }

    /**
     * Sends a prescription to the chosen pharmacy. Returns 201 for a new order, or 200 with the existing order when the
     * prescription is already with this pharmacy (safe to retry). 404 unknown prescription or pharmacy; 403 when the
     * prescription belongs to another patient; 400 when it has no medicines; 409 when the pharmacy is not available for it or
     * the prescription is already with another pharmacy.
     */
    @PostMapping("/pharmacy-orders")
    public ResponseEntity<PharmacyOrderResponse> create(@Valid @RequestBody CreatePharmacyOrderRequest request) {
        CreateResult result = pharmacyOrderService.create(request.patientId(), request.prescriptionId(), request.pharmacyId());
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.order());
    }

    /** One order with its medicines; 404 when not found, 400 when the id is not a UUID. */
    @GetMapping("/pharmacy-orders/{id}")
    public PharmacyOrderResponse get(@PathVariable UUID id) {
        return pharmacyOrderService.get(id);
    }

    /** A patient's 50 most recent orders, newest first, without medicine names; 404 for an unknown patient. */
    @GetMapping("/patients/{patientId}/pharmacy-orders")
    public List<PharmacyOrderSummaryResponse> listForPatient(@PathVariable UUID patientId) {
        return pharmacyOrderService.listForPatient(patientId);
    }

    /**
     * A pharmacy's orders, newest first, without medicine names. Optional {@code status} filter. {@code page} below 0 becomes
     * 0 and {@code size} is kept between 1 and {@value #MAX_PAGE_SIZE}. 404 for an unknown pharmacy; 400 for an unknown status.
     */
    @GetMapping("/pharmacies/{pharmacyId}/orders")
    public PageResponse<PharmacyOrderSummaryResponse> listForPharmacy(@PathVariable UUID pharmacyId,
                                                                      @RequestParam(required = false) OrderStatus status,
                                                                      @RequestParam(defaultValue = "0") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return pharmacyOrderService.listForPharmacy(pharmacyId, status, safePage, safeSize);
    }
}
