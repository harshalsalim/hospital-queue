package com.hospitalqueue.pharmacy.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.common.exception.GlobalExceptionHandler;
import com.hospitalqueue.pharmacy.dto.CreatePharmacyRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyResponse;
import com.hospitalqueue.pharmacy.service.PharmacyService;

/**
 * API tests for {@link PharmacyController} together with {@link GlobalExceptionHandler}.
 * The service is faked and no Spring context starts, so these run in milliseconds.
 */
@ExtendWith(MockitoExtension.class)
class PharmacyControllerTest {

    private static final UUID HOSPITAL_ID = UUID.randomUUID();
    private static final UUID PHARMACY_ID = UUID.randomUUID();

    @Mock
    private PharmacyService pharmacyService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new PharmacyController(pharmacyService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static PharmacyResponse pharmacy(boolean inHouse) {
        return new PharmacyResponse(PHARMACY_ID, inHouse ? HOSPITAL_ID : null, "Medi Care", inHouse,
                Instant.parse("2026-11-12T04:30:00Z"));
    }

    private static PageResponse<PharmacyResponse> emptyPage() {
        return new PageResponse<>(List.of(), 0, 20, 0, 0);
    }

    // ---- POST /api/admin/pharmacies ----

    @Test
    void create_returns201WithThePharmacy() throws Exception {
        when(pharmacyService.create(any(CreatePharmacyRequest.class))).thenReturn(pharmacy(true));

        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hospitalId\":\"" + HOSPITAL_ID + "\",\"name\":\"Medi Care\",\"inHouse\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(PHARMACY_ID.toString()))
                .andExpect(jsonPath("$.inHouse").value(true))
                .andExpect(jsonPath("$.hospitalId").value(HOSPITAL_ID.toString()));
    }

    @Test
    void create_withABlankNameReturns400() throws Exception {
        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.name").exists());

        verifyNoInteractions(pharmacyService);
    }

    @Test
    void create_withATooLongNameReturns400() throws Exception {
        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "P".repeat(256) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.name").exists());

        verifyNoInteractions(pharmacyService);
    }

    @Test
    void create_withAnInHouseValueThatIsNotABooleanOrAHospitalThatIsNotAUuidReturns400() throws Exception {
        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"P\",\"inHouse\":\"maybe\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"P\",\"hospitalId\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

        verifyNoInteractions(pharmacyService);
    }

    @Test
    void create_anInHouseWithoutAHospitalReturns400() throws Exception {
        when(pharmacyService.create(any(CreatePharmacyRequest.class)))
                .thenThrow(ApiException.badRequest("INVALID_PHARMACY", "An in-house pharmacy must belong to a hospital"));

        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"P\",\"inHouse\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PHARMACY"));
    }

    @Test
    void create_anUnknownHospitalReturns404() throws Exception {
        when(pharmacyService.create(any(CreatePharmacyRequest.class))).thenThrow(ApiException.notFound("Hospital", HOSPITAL_ID));

        mockMvc.perform(post("/api/admin/pharmacies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hospitalId\":\"" + HOSPITAL_ID + "\",\"name\":\"P\"}"))
                .andExpect(status().isNotFound());
    }

    // ---- GET /api/pharmacies ----

    @Test
    void list_withoutFiltersUsesPageZeroWithTwentyItems() throws Exception {
        when(pharmacyService.list(null, 0, 20)).thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        verify(pharmacyService).list(null, 0, 20);
    }

    @Test
    void list_passesTheHospitalFilter() throws Exception {
        when(pharmacyService.list(HOSPITAL_ID, 0, 20)).thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies").param("hospitalId", HOSPITAL_ID.toString()))
                .andExpect(status().isOk());

        verify(pharmacyService).list(HOSPITAL_ID, 0, 20);
    }

    @Test
    void list_clampsANegativePageAndAnOversizedPageSize() throws Exception {
        when(pharmacyService.list(null, 0, PharmacyController.MAX_PAGE_SIZE)).thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies").param("page", "-4").param("size", "9999"))
                .andExpect(status().isOk());

        verify(pharmacyService).list(null, 0, PharmacyController.MAX_PAGE_SIZE);
    }

    @Test
    void list_withAHospitalThatIsNotAUuidReturns400() throws Exception {
        mockMvc.perform(get("/api/pharmacies").param("hospitalId", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));

        verifyNoInteractions(pharmacyService);
    }

    // ---- GET /api/pharmacies/{id} ----

    @Test
    void get_returns200WithThePharmacy() throws Exception {
        when(pharmacyService.get(PHARMACY_ID)).thenReturn(pharmacy(false));

        mockMvc.perform(get("/api/pharmacies/{id}", PHARMACY_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Medi Care"))
                .andExpect(jsonPath("$.inHouse").value(false));
    }

    @Test
    void get_unknownIdReturns404() throws Exception {
        when(pharmacyService.get(PHARMACY_ID)).thenThrow(ApiException.notFound("Pharmacy", PHARMACY_ID));

        mockMvc.perform(get("/api/pharmacies/{id}", PHARMACY_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void get_withAnIdThatIsNotAUuidReturns400() throws Exception {
        mockMvc.perform(get("/api/pharmacies/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));

        verifyNoInteractions(pharmacyService);
    }
}
