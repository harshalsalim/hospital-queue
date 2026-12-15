package com.hospitalqueue.pharmacy.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.service.PharmacyService;

import jakarta.validation.Valid;

/**
 * Pharmacy directory endpoints: adding a pharmacy under {@code /api/admin/pharmacies} and public reads under
 * {@code /api/pharmacies}. In the authentication stage the admin endpoint will be restricted to administrators.
 */
@RestController
@RequestMapping("/api")
public class PharmacyController {

    /** Largest page size a caller can request. */
    static final int MAX_PAGE_SIZE = 100;

    private final PharmacyService pharmacyService;

    public PharmacyController(PharmacyService pharmacyService) {
        this.pharmacyService = pharmacyService;
    }

    /** Adds a pharmacy. Returns 201; 400 for invalid input; 404 for an unknown hospital. */
    @PostMapping("/admin/pharmacies")
    @ResponseStatus(HttpStatus.CREATED)
    public PharmacyResponse create(@Valid @RequestBody CreatePharmacyRequest request) {
        return pharmacyService.create(request);
    }

    /**
     * Lists the pharmacies a patient can choose. With {@code hospitalId}: independent pharmacies plus that hospital's own;
     * without it: independent pharmacies only. {@code page} below 0 becomes 0 and {@code size} is kept between 1 and
     * {@value #MAX_PAGE_SIZE}.
     */
    @GetMapping("/pharmacies")
    public PageResponse<PharmacyResponse> list(@RequestParam(required = false) UUID hospitalId,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return pharmacyService.list(hospitalId, safePage, safeSize);
    }

    /** Returns one pharmacy; 404 when not found, 400 when the id is not a UUID. */
    @GetMapping("/pharmacies/{id}")
    public PharmacyResponse get(@PathVariable UUID id) {
        return pharmacyService.get(id);
    }
}
