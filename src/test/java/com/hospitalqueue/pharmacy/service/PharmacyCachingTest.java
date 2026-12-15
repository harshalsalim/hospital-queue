package com.hospitalqueue.pharmacy.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.common.config.CacheVersions;
import com.hospitalqueue.common.config.CacheNames;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.entity.Pharmacy;
import com.hospitalqueue.pharmacy.repository.PharmacyRepository;

/**
 * Proves the cache annotations on {@link PharmacyService} work: repeated reads hit the repository once, each hospital and
 * page is cached separately, a successful create evicts the cache, and failures are neither cached nor evict anything.
 * Uses an in-memory cache, so no Redis, database or Docker is needed.
 */
@SpringJUnitConfig(PharmacyCachingTest.CachingTestConfig.class)
class PharmacyCachingTest {

    private static final UUID HOSPITAL_ID = UUID.randomUUID();

    @Configuration
    @EnableCaching
    static class CachingTestConfig {

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(CacheNames.PHARMACIES, CacheNames.VERSIONS);
        }

        @Bean
        CacheVersions cacheVersions() {
            return new CacheVersions();
        }

        @Bean
        PharmacyRepository pharmacyRepository() {
            return Mockito.mock(PharmacyRepository.class);
        }

        @Bean
        HospitalService hospitalService() {
            return Mockito.mock(HospitalService.class);
        }

        @Bean
        PharmacyService pharmacyService(PharmacyRepository pharmacyRepository, HospitalService hospitalService) {
            return new PharmacyService(pharmacyRepository, hospitalService);
        }
    }

    @Autowired
    private PharmacyService pharmacyService;

    @Autowired
    private PharmacyRepository pharmacyRepository;

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private CacheManager cacheManager;

    private static Page<Pharmacy> emptyPage() {
        return new PageImpl<>(List.of(), PageRequest.of(0, 20), 0);
    }

    @BeforeEach
    void resetMocksAndCache() {
        Mockito.reset(pharmacyRepository, hospitalService);
        for (String name : cacheManager.getCacheNames()) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
        when(pharmacyRepository.findByHospitalIdIsNull(any(Pageable.class))).thenReturn(emptyPage());
        when(pharmacyRepository.findByHospitalIdIsNullOrHospitalId(any(UUID.class), any(Pageable.class))).thenReturn(emptyPage());
    }

    @Test
    void list_isCachedPerHospitalAndPage() {
        pharmacyService.list(null, 0, 20);
        pharmacyService.list(null, 0, 20);
        verify(pharmacyRepository, times(1)).findByHospitalIdIsNull(any(Pageable.class));

        pharmacyService.list(null, 1, 20);
        verify(pharmacyRepository, times(2)).findByHospitalIdIsNull(any(Pageable.class));

        pharmacyService.list(HOSPITAL_ID, 0, 20);
        pharmacyService.list(HOSPITAL_ID, 0, 20);
        verify(pharmacyRepository, times(1)).findByHospitalIdIsNullOrHospitalId(any(UUID.class), any(Pageable.class));
    }

    @Test
    void get_isServedFromCacheOnTheSecondCall() {
        UUID id = UUID.randomUUID();
        when(pharmacyRepository.findById(id)).thenReturn(Optional.of(new Pharmacy(null, "Medi Care", false)));

        pharmacyService.get(id);
        pharmacyService.get(id);

        verify(pharmacyRepository, times(1)).findById(id);
    }

    @Test
    void get_notFoundIsNotCached() {
        UUID id = UUID.randomUUID();
        when(pharmacyRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pharmacyService.get(id)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> pharmacyService.get(id)).isInstanceOf(ApiException.class);

        verify(pharmacyRepository, times(2)).findById(id);
    }

    @Test
    void create_evictsTheCachedReads() {
        when(pharmacyRepository.save(any(Pharmacy.class))).thenAnswer(invocation -> invocation.getArgument(0));

        pharmacyService.list(null, 0, 20);
        pharmacyService.create(new CreatePharmacyRequest(null, "New Pharmacy", null));
        pharmacyService.list(null, 0, 20);

        verify(pharmacyRepository, times(2)).findByHospitalIdIsNull(any(Pageable.class));
    }

    @Test
    void create_thatFailsDoesNotEvictTheCache() {
        pharmacyService.list(null, 0, 20);

        assertThatThrownBy(() -> pharmacyService.create(new CreatePharmacyRequest(null, "Orphan", true)))
                .isInstanceOf(ApiException.class);
        pharmacyService.list(null, 0, 20);

        verify(pharmacyRepository, times(1)).findByHospitalIdIsNull(any(Pageable.class));
    }

    @Test
    void create_makesTheEarlierListEntriesUnreachableForEveryPageAndFilter() {
        when(pharmacyRepository.save(any(Pharmacy.class))).thenAnswer(invocation -> invocation.getArgument(0));
        pharmacyService.list(null, 0, 20);
        pharmacyService.list(null, 1, 20);
        pharmacyService.list(HOSPITAL_ID, 0, 20);

        pharmacyService.create(new CreatePharmacyRequest(null, "New Pharmacy", null));
        pharmacyService.list(null, 0, 20);
        pharmacyService.list(null, 1, 20);
        pharmacyService.list(HOSPITAL_ID, 0, 20);

        verify(pharmacyRepository, times(4)).findByHospitalIdIsNull(any(Pageable.class));
        verify(pharmacyRepository, times(2)).findByHospitalIdIsNullOrHospitalId(any(UUID.class), any(Pageable.class));
    }
}
