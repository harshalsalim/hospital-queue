package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.hospitalqueue.admin.dto.CreateHospitalRequest;
import com.hospitalqueue.admin.dto.CreateSpecialtyRequest;
import com.hospitalqueue.admin.dto.HospitalResponse;
import com.hospitalqueue.admin.dto.SpecialtyResponse;
import com.hospitalqueue.admin.service.HospitalService;
import com.hospitalqueue.admin.service.SpecialtyService;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.auth.security.AuthenticatedUser;
import com.hospitalqueue.auth.security.JwtService;
import com.hospitalqueue.doctor.dto.CreateDoctorRequest;
import com.hospitalqueue.doctor.dto.DoctorResponse;
import com.hospitalqueue.doctor.service.DoctorService;
import com.jayway.jsonpath.JsonPath;

/**
 * Sign-in and token checking through the REAL security chain and a REAL PostgreSQL (Docker must be running): login,
 * the token opening {@code /api/auth/me}, 401 JSON for missing, forged or tampered tokens, the account lock (including
 * simultaneous wrong guesses), BCrypt storage, and the role/link rules of the database.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AuthIntegrationTest {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private SpecialtyService specialtyService;

    @Autowired
    private DoctorService doctorService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ---- helpers ----

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.test";
    }

    private AppUser createSystemAdmin(String email) {
        return userRepository.saveAndFlush(new AppUser(Role.SYSTEM_ADMIN, email, passwordEncoder.encode(PASSWORD), null, null, null, null));
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private String accessTokenOf(MvcResult loginResult) throws Exception {
        return JsonPath.read(loginResult.getResponse().getContentAsString(), "$.accessToken");
    }

    private int failedCount(UUID userId) {
        return jdbcClient.sql("SELECT failed_login_count FROM app_user WHERE id = :id").param("id", userId)
                .query(Integer.class).single();
    }

    private boolean isLocked(UUID userId) {
        return jdbcClient.sql("SELECT locked_until IS NOT NULL AND locked_until > now() FROM app_user WHERE id = :id")
                .param("id", userId).query(Boolean.class).single();
    }

    // ---- tests ----

    @Test
    void aStaffMemberSignsInAndTheTokenOpensMe() throws Exception {
        String email = uniqueEmail();
        AppUser admin = createSystemAdmin(email);

        MvcResult result = login(email.toUpperCase(), PASSWORD);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.tokenType")).isEqualTo("Bearer");
        assertThat((Integer) JsonPath.read(body, "$.expiresInSeconds")).isEqualTo(900);
        assertThat((String) JsonPath.read(body, "$.role")).isEqualTo("SYSTEM_ADMIN");

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + accessTokenOf(result)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.role").value("SYSTEM_ADMIN"));
    }

    @Test
    void meWithoutAValidTokenIsAnUnauthorizedJsonErrorInTheUsualShape() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.message").value("Authentication is required"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.details").exists());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void aTamperedOrForeignTokenIsRefused() throws Exception {
        String email = uniqueEmail();
        createSystemAdmin(email);
        String token = accessTokenOf(login(email, PASSWORD));
        String tampered = token.substring(0, token.length() - 3) + (token.endsWith("AAA") ? "BBB" : "AAA");
        AuthenticatedUser someone = new AuthenticatedUser(UUID.randomUUID(), Role.SYSTEM_ADMIN, null, null, null, null);
        String foreign = new JwtService("a-completely-different-secret-" + "0123456789".repeat(2), "hospital-queue", 15, Clock.systemUTC())
                .issueAccessToken(someone);

        for (String bad : new String[] {tampered, foreign}) {
            mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + bad)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void aWrongPasswordAndAnUnknownEmailGetTheIdenticalAnswer() throws Exception {
        String email = uniqueEmail();
        createSystemAdmin(email);

        MvcResult wrongPassword = login(email, "wrong-password");
        MvcResult unknownEmail = login(uniqueEmail(), PASSWORD);

        assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknownEmail.getResponse().getStatus()).isEqualTo(401);
        assertThat((String) JsonPath.read(wrongPassword.getResponse().getContentAsString(), "$.code")).isEqualTo("INVALID_CREDENTIALS");
        assertThat((String) JsonPath.read(unknownEmail.getResponse().getContentAsString(), "$.code")).isEqualTo("INVALID_CREDENTIALS");
        assertThat((String) JsonPath.read(wrongPassword.getResponse().getContentAsString(), "$.message"))
                .isEqualTo(JsonPath.read(unknownEmail.getResponse().getContentAsString(), "$.message"));
    }

    @Test
    void fiveWrongPasswordsLockTheAccountAndTheLockExpires() throws Exception {
        String email = uniqueEmail();
        AppUser admin = createSystemAdmin(email);

        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong-password-" + i).getResponse().getStatus()).isEqualTo(401);
        }
        assertThat(failedCount(admin.getId())).isEqualTo(5);
        assertThat(isLocked(admin.getId())).isTrue();

        MvcResult lockedOut = login(email, PASSWORD);
        assertThat(lockedOut.getResponse().getStatus()).isEqualTo(429);
        assertThat((String) JsonPath.read(lockedOut.getResponse().getContentAsString(), "$.code")).isEqualTo("TOO_MANY_ATTEMPTS");

        jdbcClient.sql("UPDATE app_user SET locked_until = now() - interval '1 minute' WHERE id = :id")
                .param("id", admin.getId()).update();
        assertThat(login(email, "wrong-again").getResponse().getStatus()).isEqualTo(401);
        assertThat(failedCount(admin.getId())).isEqualTo(1);
        assertThat(isLocked(admin.getId())).isFalse();

        assertThat(login(email, PASSWORD).getResponse().getStatus()).isEqualTo(200);
        assertThat(failedCount(admin.getId())).isZero();
    }

    @Test
    void simultaneousWrongGuessesAreAllCountedSoTheLockStillEngages() throws Exception {
        String email = uniqueEmail();
        AppUser admin = createSystemAdmin(email);
        int attempts = 8;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return login(email, "wrong-password").getResponse().getStatus();
            }));
        }
        go.countDown();

        for (Future<Integer> future : futures) {
            assertThat(future.get(60, TimeUnit.SECONDS)).isIn(401, 429);
        }
        pool.shutdown();

        assertThat(failedCount(admin.getId())).isGreaterThanOrEqualTo(5);
        assertThat(isLocked(admin.getId())).isTrue();
        assertThat(login(email, PASSWORD).getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void passwordsAreStoredOnlyAsBcryptHashes() {
        String email = uniqueEmail();
        AppUser admin = createSystemAdmin(email);

        String stored = jdbcClient.sql("SELECT password_hash FROM app_user WHERE id = :id").param("id", admin.getId())
                .query(String.class).single();

        assertThat(stored).startsWith("$2").doesNotContain(PASSWORD);
    }

    @Test
    void aDoctorAccountMustPointToADoctorAndItsTokenCarriesTheLinks() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        HospitalResponse hospital = hospitalService.create(new CreateHospitalRequest("Auth Hospital " + suffix, "Test address " + suffix));
        SpecialtyResponse specialty = specialtyService.create(new CreateSpecialtyRequest("Auth Specialty " + suffix));
        DoctorResponse doctor = doctorService.create(hospital.id(),
                new CreateDoctorRequest(specialty.id(), "Dr. Auth " + suffix, "Test Council", "AUTH-" + suffix));
        String hash = passwordEncoder.encode(PASSWORD);

        assertThatThrownBy(() -> userRepository.saveAndFlush(
                new AppUser(Role.DOCTOR, uniqueEmail(), hash, hospital.id(), null, null, null)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> userRepository.saveAndFlush(
                new AppUser(Role.SYSTEM_ADMIN, uniqueEmail(), hash, hospital.id(), null, null, null)))
                .isInstanceOf(DataIntegrityViolationException.class);

        String email = uniqueEmail();
        userRepository.saveAndFlush(new AppUser(Role.DOCTOR, email, hash, hospital.id(), null, null, doctor.id()));
        MvcResult result = login(email, PASSWORD);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + accessTokenOf(result)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("DOCTOR"))
                .andExpect(jsonPath("$.hospitalId").value(hospital.id().toString()))
                .andExpect(jsonPath("$.doctorId").value(doctor.id().toString()));
    }

    @Test
    void otherEndpointsStayOpenForNowWhileAccountsAreIntroduced() throws Exception {
        mvc.perform(get("/api/hospitals")).andExpect(status().isOk());
        mvc.perform(get("/api/specialties")).andExpect(status().isOk());
    }
}
