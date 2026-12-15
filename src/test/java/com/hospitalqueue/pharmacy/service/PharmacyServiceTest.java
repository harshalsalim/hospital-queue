package com.hospitalqueue.pharmacy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.entity.Pharmacy;
import com.hospitalqueue.pharmacy.repository.PharmacyRepository;

/** Unit tests for {@link PharmacyService}: the repository and the admin module's service are faked. */
@ExtendWith(MockitoExtension.class)
class PharmacyServiceTest {

    private static final UUID HOSPITAL_ID = UUID.randomUUID();

    @Mock
    private PharmacyRepository pharmacyRepository;

    @Mock
    private HospitalService hospitalService;

    @InjectMocks
    private PharmacyService pharmacyService;

    private static Pharmacy stored(UUID hospitalId, String name, boolean inHouse) {
        Pharmacy pharmacy = new Pharmacy(hospitalId, name, inHouse);
        ReflectionTestUtils.setField(pharmacy, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(pharmacy, "createdAt", Instant.parse("2026-11-12T04:30:00Z"));
        return pharmacy;
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    // ---- create ----

    @Test
    void create_anIndependentPharmacyHasNoHospitalAndATrimmedName() {
        when(pharmacyRepository.save(any(Pharmacy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PharmacyResponse response = pharmacyService.create(new CreatePharmacyRequest(null, "  Medi Care  ", null));

        ArgumentCaptor<Pharmacy> saved = ArgumentCaptor.forClass(Pharmacy.class);
        verify(pharmacyRepository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Medi Care");
        assertThat(saved.getValue().getHospitalId()).isNull();
        assertThat(saved.getValue().isInHouse()).isFalse();
        assertThat(response.name()).isEqualTo("Medi Care");
        verifyNoInteractions(hospitalService);
    }

    @Test
    void create_anInHouseFlagThatIsFalseOrMissingCountsAsFalse() {
        when(hospitalService.exists(HOSPITAL_ID)).thenReturn(true);
        when(pharmacyRepository.save(any(Pharmacy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PharmacyResponse response = pharmacyService.create(new CreatePharmacyRequest(HOSPITAL_ID, "Partner Pharmacy", false));

        assertThat(response.inHouse()).isFalse();
        assertThat(response.hospitalId()).isEqualTo(HOSPITAL_ID);
    }

    @Test
    void create_anInHouseHospitalPharmacyKeepsItsHospital() {
        when(hospitalService.exists(HOSPITAL_ID)).thenReturn(true);
        when(pharmacyRepository.save(any(Pharmacy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PharmacyResponse response = pharmacyService.create(new CreatePharmacyRequest(HOSPITAL_ID, "City Hospital Pharmacy", true));

        assertThat(response.inHouse()).isTrue();
        assertThat(response.hospitalId()).isEqualTo(HOSPITAL_ID);
    }

    @Test
    void create_anInHousePharmacyWithoutAHospitalIsRefused() {
        assertThatThrownBy(() -> pharmacyService.create(new CreatePharmacyRequest(null, "Orphan", true)))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "INVALID_PHARMACY"));

        verify(pharmacyRepository, never()).save(any(Pharmacy.class));
    }

    @Test
    void create_aPharmacyOfAnUnknownHospitalIsRefused() {
        when(hospitalService.exists(HOSPITAL_ID)).thenReturn(false);

        assertThatThrownBy(() -> pharmacyService.create(new CreatePharmacyRequest(HOSPITAL_ID, "Ghost Pharmacy", true)))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verify(pharmacyRepository, never()).save(any(Pharmacy.class));
    }

    // ---- list ----

    @Test
    void list_withoutAHospitalReturnsOnlyIndependentPharmaciesSortedByNameThenId() {
        Page<Pharmacy> page = new PageImpl<>(List.of(stored(null, "Alpha Pharmacy", false)), PageRequest.of(0, 20), 1);
        when(pharmacyRepository.findByHospitalIdIsNull(any(Pageable.class))).thenReturn(page);

        PageResponse<PharmacyResponse> response = pharmacyService.list(null, 0, 20);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(pharmacyRepository).findByHospitalIdIsNull(pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
        assertThat(pageable.getValue().getSort().getOrderFor("name")).isNotNull();
        assertThat(pageable.getValue().getSort().getOrderFor("id")).isNotNull();
        assertThat(response.content()).extracting(PharmacyResponse::name).containsExactly("Alpha Pharmacy");
        assertThat(response.totalElements()).isEqualTo(1);
        verify(pharmacyRepository, never()).findByHospitalIdIsNullOrHospitalId(any(UUID.class), any(Pageable.class));
    }

    @Test
    void list_withAHospitalAddsThatHospitalsOwnPharmacies() {
        Page<Pharmacy> page = new PageImpl<>(List.of(
                stored(null, "Independent", false), stored(HOSPITAL_ID, "Hospital Pharmacy", true)),
                PageRequest.of(1, 5), 7);
        when(pharmacyRepository.findByHospitalIdIsNullOrHospitalId(eq(HOSPITAL_ID), any(Pageable.class))).thenReturn(page);

        PageResponse<PharmacyResponse> response = pharmacyService.list(HOSPITAL_ID, 1, 5);

        assertThat(response.content()).extracting(PharmacyResponse::name).containsExactly("Independent", "Hospital Pharmacy");
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(5);
        assertThat(response.totalElements()).isEqualTo(7);
        verify(pharmacyRepository, never()).findByHospitalIdIsNull(any(Pageable.class));
    }

    // ---- get / exists ----

    @Test
    void get_returnsThePharmacy() {
        Pharmacy pharmacy = stored(HOSPITAL_ID, "Hospital Pharmacy", true);
        when(pharmacyRepository.findById(pharmacy.getId())).thenReturn(Optional.of(pharmacy));

        PharmacyResponse response = pharmacyService.get(pharmacy.getId());

        assertThat(response.name()).isEqualTo("Hospital Pharmacy");
        assertThat(response.inHouse()).isTrue();
        assertThat(response.hospitalId()).isEqualTo(HOSPITAL_ID);
    }

    @Test
    void get_unknownPharmacyThrowsNotFound() {
        UUID id = UUID.randomUUID();
        when(pharmacyRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pharmacyService.get(id))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));
    }

    @Test
    void exists_delegatesToTheRepository() {
        UUID known = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        when(pharmacyRepository.existsById(known)).thenReturn(true);
        when(pharmacyRepository.existsById(unknown)).thenReturn(false);

        assertThat(pharmacyService.exists(known)).isTrue();
        assertThat(pharmacyService.exists(unknown)).isFalse();
    }
}
