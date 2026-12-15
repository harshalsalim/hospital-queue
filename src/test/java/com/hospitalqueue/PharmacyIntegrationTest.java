package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.hospitalqueue.admin.dto.CreateHospitalRequest;
import com.hospitalqueue.admin.dto.HospitalResponse;
import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.service.PharmacyService;

/**
 * The pharmacy directory against a REAL PostgreSQL and Redis (Docker must be running): which pharmacies a patient of a
 * hospital can choose, name ordering, the database rule that an in-house pharmacy needs a hospital, and that the Redis
 * cache is cleared when a pharmacy is added (the cache lives 10 minutes, so stale data would show immediately).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PharmacyIntegrationTest {

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private PharmacyService pharmacyService;

    @Autowired
    private JdbcClient jdbcClient;

    private HospitalResponse createHospital(String label) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return hospitalService.create(new CreateHospitalRequest(label + " Hospital " + suffix, "Test address " + suffix));
    }

    private List<UUID> idsOf(PageResponse<PharmacyResponse> page) {
        return page.content().stream().map(PharmacyResponse::id).toList();
    }

    private static String codeOf(Throwable failure) {
        return failure instanceof ApiException apiException ? apiException.getCode() : failure.getClass().getSimpleName();
    }

    @Test
    void aPatientOfAHospitalSeesIndependentPharmaciesAndThatHospitalsOwnButNeverAnotherHospitalsOwn() {
        HospitalResponse hospitalA = createHospital("A");
        HospitalResponse hospitalB = createHospital("B");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        PharmacyResponse independent = pharmacyService.create(new CreatePharmacyRequest(null, "Independent " + suffix, null));
        PharmacyResponse ownOfA = pharmacyService.create(new CreatePharmacyRequest(hospitalA.id(), "Own of A " + suffix, true));
        PharmacyResponse ownOfB = pharmacyService.create(new CreatePharmacyRequest(hospitalB.id(), "Own of B " + suffix, true));

        List<UUID> forHospitalA = idsOf(pharmacyService.list(hospitalA.id(), 0, 100));
        List<UUID> forHospitalB = idsOf(pharmacyService.list(hospitalB.id(), 0, 100));
        List<UUID> withoutHospital = idsOf(pharmacyService.list(null, 0, 100));

        assertThat(forHospitalA).contains(independent.id(), ownOfA.id()).doesNotContain(ownOfB.id());
        assertThat(forHospitalB).contains(independent.id(), ownOfB.id()).doesNotContain(ownOfA.id());
        assertThat(withoutHospital).contains(independent.id()).doesNotContain(ownOfA.id(), ownOfB.id());
        assertThat(ownOfA.inHouse()).isTrue();
        assertThat(ownOfA.hospitalId()).isEqualTo(hospitalA.id());
        assertThat(independent.hospitalId()).isNull();
    }

    @Test
    void theDirectoryIsSortedByName() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        pharmacyService.create(new CreatePharmacyRequest(null, "Ccc " + suffix, null));
        pharmacyService.create(new CreatePharmacyRequest(null, "Aaa " + suffix, null));
        pharmacyService.create(new CreatePharmacyRequest(null, "Bbb " + suffix, null));

        List<String> ours = pharmacyService.list(null, 0, 100).content().stream()
                .map(PharmacyResponse::name)
                .filter(name -> name.endsWith(suffix))
                .toList();

        assertThat(ours).containsExactly("Aaa " + suffix, "Bbb " + suffix, "Ccc " + suffix);
    }

    @Test
    void aPharmacyAddedAfterAReadShowsUpAtOnceBecauseTheCacheIsCleared() {
        pharmacyService.list(null, 0, 100);
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        PharmacyResponse added = pharmacyService.create(new CreatePharmacyRequest(null, "Added later " + suffix, null));

        assertThat(idsOf(pharmacyService.list(null, 0, 100))).contains(added.id());
        assertThat(pharmacyService.get(added.id()).name()).isEqualTo("Added later " + suffix);
    }

    @Test
    void theApplicationRefusesInvalidPharmacies() {
        assertThatThrownBy(() -> pharmacyService.create(new CreatePharmacyRequest(null, "Orphan in-house", true)))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("INVALID_PHARMACY"));
        assertThatThrownBy(() -> pharmacyService.create(new CreatePharmacyRequest(UUID.randomUUID(), "Ghost hospital", false)))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> pharmacyService.get(UUID.randomUUID()))
                .satisfies(failure -> assertThat(codeOf(failure)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void theDatabaseItselfRefusesAnInHousePharmacyWithoutAHospital() {
        assertThatThrownBy(() -> jdbcClient
                .sql("INSERT INTO pharmacy (id, name, is_in_house) VALUES (:id, :name, true)")
                .param("id", UUID.randomUUID())
                .param("name", "Raw insert without hospital")
                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
