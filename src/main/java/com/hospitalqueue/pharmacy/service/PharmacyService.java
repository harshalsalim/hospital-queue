package com.hospitalqueue.pharmacy.service;

import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.common.config.CacheNames;
import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.entity.Pharmacy;
import com.hospitalqueue.pharmacy.repository.PharmacyRepository;

/**
 * Business logic for the pharmacy directory: which pharmacies exist and which of them a patient can choose.
 *
 * <p>The directory is read often and changes rarely, so reads are cached in Redis. List pages carry the version token of
 * the "pharmacies" family in their key (see {@code CacheVersions}); adding a pharmacy evicts that token after the
 * transaction commits, which makes every cached page unreachable at once. Hospitals belong to the admin module and are
 * checked through {@link HospitalService}.
 */
@Service
public class PharmacyService {

    private final PharmacyRepository pharmacyRepository;
    private final HospitalService hospitalService;

    public PharmacyService(PharmacyRepository pharmacyRepository, HospitalService hospitalService) {
        this.pharmacyRepository = pharmacyRepository;
        this.hospitalService = hospitalService;
    }

    /**
     * Adds a pharmacy. An in-house pharmacy must have a hospital (the database enforces this too); an independent
     * pharmacy has none.
     *
     * @param request validated request body
     * @return the saved pharmacy
     * @throws ApiException 400 {@code INVALID_PHARMACY} for an in-house pharmacy without a hospital; 404 when the
     *                      hospital does not exist
     */
    @Transactional
    @CacheEvict(cacheNames = CacheNames.VERSIONS, key = "'" + CacheNames.PHARMACIES + "'")
    public PharmacyResponse create(CreatePharmacyRequest request) {
        boolean inHouse = Boolean.TRUE.equals(request.inHouse());
        UUID hospitalId = request.hospitalId();
        if (inHouse && hospitalId == null) {
            throw ApiException.badRequest("INVALID_PHARMACY", "An in-house pharmacy must belong to a hospital");
        }
        if (hospitalId != null && !hospitalService.exists(hospitalId)) {
            throw ApiException.notFound("Hospital", hospitalId);
        }
        Pharmacy saved = pharmacyRepository.save(new Pharmacy(hospitalId, request.name().trim(), inHouse));
        return toResponse(saved);
    }

    /**
     * Lists the pharmacies a patient can choose, sorted by name. With a hospital: independent pharmacies plus that
     * hospital's own. Without one: independent pharmacies only. An unknown hospital simply gives the independent ones.
     *
     * @param hospitalId optional hospital of the prescription
     * @param page       zero-based page number
     * @param size       page size; the controller keeps it within the allowed range
     * @return the requested page
     */
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CacheNames.PHARMACIES,
            key = "'v' + @cacheVersions.of('" + CacheNames.PHARMACIES + "') + ':h:' + #hospitalId + ':p:' + #page + ':' + #size")
    public PageResponse<PharmacyResponse> list(UUID hospitalId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("name").and(Sort.by("id")));
        Page<Pharmacy> result = hospitalId == null
                ? pharmacyRepository.findByHospitalIdIsNull(pageable)
                : pharmacyRepository.findByHospitalIdIsNullOrHospitalId(hospitalId, pageable);
        return PageResponse.of(result, this::toResponse);
    }

    /**
     * Finds one pharmacy.
     *
     * @param id pharmacy id
     * @return the pharmacy
     * @throws ApiException 404 when no pharmacy has this id (not cached)
     */
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CacheNames.PHARMACIES, key = "'id:' + #id")
    public PharmacyResponse get(UUID id) {
        Pharmacy pharmacy = pharmacyRepository.findById(id).orElseThrow(() -> ApiException.notFound("Pharmacy", id));
        return toResponse(pharmacy);
    }

    /**
     * Cheap existence check for other modules.
     *
     * @param id pharmacy id
     * @return true when the pharmacy exists
     */
    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return pharmacyRepository.existsById(id);
    }

    private PharmacyResponse toResponse(Pharmacy pharmacy) {
        return new PharmacyResponse(pharmacy.getId(), pharmacy.getHospitalId(), pharmacy.getName(),
                pharmacy.isInHouse(), pharmacy.getCreatedAt());
    }
}
