package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.patient.dto.RegisterPatientRequest;
import com.hospitalqueue.patient.service.PatientService;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;

/**
 * Refresh tokens and phone-code sign-in through the REAL security chain and a REAL PostgreSQL (Docker must be running):
 * rotation, reuse detection, sign-out, expiry and simultaneous refreshes; and for patients the code request, the guess
 * limit, the request limit, single use of a code and simultaneous verifications.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SessionIntegrationTest {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PatientService patientService;

    @Autowired
    private JdbcClient jdbcClient;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ---- helpers ----

    private MvcResult postJson(String url, String body) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private static int statusOf(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private static String read(MvcResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String refreshBody(String refreshToken) {
        return "{\"refreshToken\":\"" + refreshToken + "\"}";
    }

    private MvcResult staffLogin() throws Exception {
        String email = "staff-" + UUID.randomUUID() + "@example.test";
        userRepository.saveAndFlush(new AppUser(Role.SYSTEM_ADMIN, email, passwordEncoder.encode(PASSWORD), null, null, null, null));
        return postJson("/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
    }

    private static String randomPhone() {
        return String.format("9%09d", ThreadLocalRandom.current().nextLong(0, 1_000_000_000L));
    }

    private UUID registerPatient(String phone) {
        return patientService.register(new RegisterPatientRequest(phone, null)).id();
    }

    private MvcResult requestCode(String phone) throws Exception {
        return postJson("/api/auth/otp/request", "{\"phoneNumber\":\"" + phone + "\"}");
    }

    private static String devCodeOf(MvcResult result) throws Exception {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), "$.devCode");
        } catch (PathNotFoundException absent) {
            return null;
        }
    }

    private MvcResult verifyCode(String phone, String code) throws Exception {
        return postJson("/api/auth/otp/verify", "{\"phoneNumber\":\"" + phone + "\",\"code\":\"" + code + "\"}");
    }

    private static String aWrongCodeFor(String realCode) {
        return "000000".equals(realCode) ? "111111" : "000000";
    }

    // ---- refresh tokens ----

    @Test
    void refreshingRotatesTheTokenAndAReusedOldTokenRevokesTheWholeSession() throws Exception {
        MvcResult login = staffLogin();
        String firstRefresh = read(login, "$.refreshToken");

        MvcResult renewed = postJson("/api/auth/refresh", refreshBody(firstRefresh));
        assertThat(statusOf(renewed)).isEqualTo(200);
        String secondRefresh = read(renewed, "$.refreshToken");
        assertThat(secondRefresh).isNotEqualTo(firstRefresh);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + read(renewed, "$.accessToken")))
                .andExpect(status().isOk());

        MvcResult replay = postJson("/api/auth/refresh", refreshBody(firstRefresh));
        assertThat(statusOf(replay)).isEqualTo(401);
        assertThat(read(replay, "$.code")).isEqualTo("REFRESH_TOKEN_REUSED");
        assertThat(statusOf(postJson("/api/auth/refresh", refreshBody(secondRefresh)))).isEqualTo(401);
    }

    @Test
    void refreshTokensAreStoredOnlyAsHashes() throws Exception {
        String refreshToken = read(staffLogin(), "$.refreshToken");

        long plain = jdbcClient.sql("SELECT count(*) FROM refresh_token WHERE token_hash = :t").param("t", refreshToken)
                .query(Long.class).single();
        long hashed = jdbcClient.sql("SELECT count(*) FROM refresh_token WHERE token_hash = :t").param("t", sha256(refreshToken))
                .query(Long.class).single();

        assertThat(plain).isZero();
        assertThat(hashed).isEqualTo(1);
    }

    @Test
    void signingOutEndsTheSessionAndIsSafeToRepeat() throws Exception {
        String refreshToken = read(staffLogin(), "$.refreshToken");

        assertThat(statusOf(postJson("/api/auth/logout", refreshBody(refreshToken)))).isEqualTo(204);
        assertThat(statusOf(postJson("/api/auth/refresh", refreshBody(refreshToken)))).isEqualTo(401);
        assertThat(statusOf(postJson("/api/auth/logout", refreshBody(refreshToken)))).isEqualTo(204);
        assertThat(statusOf(postJson("/api/auth/logout", refreshBody("a-token-that-never-existed")))).isEqualTo(204);
    }

    @Test
    void anExpiredRefreshTokenIsRefused() throws Exception {
        String refreshToken = read(staffLogin(), "$.refreshToken");
        jdbcClient.sql("UPDATE refresh_token SET expires_at = now() - interval '1 minute' WHERE token_hash = :t")
                .param("t", sha256(refreshToken)).update();

        MvcResult result = postJson("/api/auth/refresh", refreshBody(refreshToken));

        assertThat(statusOf(result)).isEqualTo(401);
        assertThat(read(result, "$.code")).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void anUnknownRefreshTokenIsRefused() throws Exception {
        MvcResult result = postJson("/api/auth/refresh", refreshBody("a-token-that-never-existed"));

        assertThat(statusOf(result)).isEqualTo(401);
        assertThat(read(result, "$.code")).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void simultaneousRefreshesWithTheSameTokenLetExactlyOneThroughAndRevokeTheSession() throws Exception {
        String refreshToken = read(staffLogin(), "$.refreshToken");
        int attempts = 6;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return postJson("/api/auth/refresh", refreshBody(refreshToken));
            }));
        }
        go.countDown();

        List<MvcResult> results = new ArrayList<>();
        for (Future<MvcResult> future : futures) {
            results.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();

        List<MvcResult> succeeded = results.stream().filter(result -> statusOf(result) == 200).toList();
        assertThat(succeeded).hasSize(1);
        assertThat(results.stream().filter(result -> statusOf(result) != 200))
                .hasSize(attempts - 1)
                .allSatisfy(result -> assertThat(statusOf(result)).isEqualTo(401));
        String winnersNewToken = read(succeeded.get(0), "$.refreshToken");
        assertThat(statusOf(postJson("/api/auth/refresh", refreshBody(winnersNewToken)))).isEqualTo(401);
    }

    // ---- phone codes ----

    @Test
    void aPatientSignsInWithAPhoneCodeAndCanRefresh() throws Exception {
        String phone = randomPhone();
        UUID patientId = registerPatient(phone);

        MvcResult requested = requestCode(phone);
        assertThat(statusOf(requested)).isEqualTo(202);
        String code = devCodeOf(requested);
        assertThat(code).matches("\\d{6}");

        MvcResult verified = verifyCode(phone, code);
        assertThat(statusOf(verified)).isEqualTo(200);
        assertThat(read(verified, "$.role")).isEqualTo("PATIENT");
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + read(verified, "$.accessToken")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PATIENT"))
                .andExpect(jsonPath("$.patientId").value(patientId.toString()));
        assertThat(statusOf(postJson("/api/auth/refresh", refreshBody(read(verified, "$.refreshToken"))))).isEqualTo(200);

        assertThat(statusOf(verifyCode(phone, code))).isEqualTo(401);
        String secondCode = devCodeOf(requestCode(phone));
        assertThat(statusOf(verifyCode("+91" + phone, secondCode))).isEqualTo(200);
        assertThat(jdbcClient.sql("SELECT count(*) FROM app_user WHERE patient_id = :id").param("id", patientId)
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aCodeAllowsOnlyFiveGuessesAndThenEvenTheRightCodeFails() throws Exception {
        String phone = randomPhone();
        registerPatient(phone);
        String code = devCodeOf(requestCode(phone));

        for (int i = 0; i < 5; i++) {
            MvcResult wrong = verifyCode(phone, aWrongCodeFor(code));
            assertThat(statusOf(wrong)).isEqualTo(401);
            assertThat(read(wrong, "$.code")).isEqualTo("INVALID_OTP");
        }

        assertThat(statusOf(verifyCode(phone, code))).isEqualTo(401);
    }

    @Test
    void aNewCodeRetiresTheOldOne() throws Exception {
        String phone = randomPhone();
        registerPatient(phone);
        String oldCode = devCodeOf(requestCode(phone));
        String newCode = devCodeOf(requestCode(phone));

        if (!oldCode.equals(newCode)) {
            assertThat(statusOf(verifyCode(phone, oldCode))).isEqualTo(401);
        }
        assertThat(statusOf(verifyCode(phone, newCode))).isEqualTo(200);
    }

    @Test
    void onlyThreeCodesCanBeRequestedPerTenMinutesForRegisteredAndUnknownNumbersAlike() throws Exception {
        String registered = randomPhone();
        registerPatient(registered);
        String unknown = randomPhone();

        for (String phone : new String[] {registered, unknown}) {
            for (int i = 0; i < 3; i++) {
                assertThat(statusOf(requestCode(phone))).isEqualTo(202);
            }
            MvcResult fourth = requestCode(phone);
            assertThat(statusOf(fourth)).isEqualTo(429);
            assertThat(read(fourth, "$.code")).isEqualTo("OTP_REQUEST_LIMIT");
        }
    }

    @Test
    void aNumberThatIsNotAPatientGetsTheSameAnswerButNoCode() throws Exception {
        String phone = randomPhone();

        MvcResult requested = requestCode(phone);

        assertThat(statusOf(requested)).isEqualTo(202);
        assertThat(devCodeOf(requested)).isNull();
        for (String guess : new String[] {"000000", "123456"}) {
            MvcResult verified = verifyCode(phone, guess);
            assertThat(statusOf(verified)).isEqualTo(401);
            assertThat(read(verified, "$.code")).isEqualTo("INVALID_OTP");
        }
    }

    @Test
    void anExpiredCodeIsRefused() throws Exception {
        String phone = randomPhone();
        registerPatient(phone);
        String code = devCodeOf(requestCode(phone));
        jdbcClient.sql("UPDATE otp_challenge SET expires_at = now() - interval '1 second' WHERE phone_number = :p")
                .param("p", "+91" + phone).update();

        assertThat(statusOf(verifyCode(phone, code))).isEqualTo(401);
    }

    @Test
    void codesAreStoredOnlyAsBcryptHashes() throws Exception {
        String phone = randomPhone();
        registerPatient(phone);
        String code = devCodeOf(requestCode(phone));

        String stored = jdbcClient.sql("SELECT code_hash FROM otp_challenge WHERE phone_number = :p ORDER BY created_at DESC LIMIT 1")
                .param("p", "+91" + phone).query(String.class).single();

        assertThat(stored).startsWith("$2").doesNotContain(code);
    }

    @Test
    void anInvalidPhoneNumberIsABadRequest() throws Exception {
        assertThat(statusOf(requestCode("12345"))).isEqualTo(400);
        assertThat(statusOf(verifyCode("12345", "123456"))).isEqualTo(400);
    }

    @Test
    void theSameCodeVerifiedBySeveralRequestsAtOnceSignsInExactlyOnce() throws Exception {
        String phone = randomPhone();
        UUID patientId = registerPatient(phone);
        String code = devCodeOf(requestCode(phone));
        int attempts = 4;

        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return statusOf(verifyCode(phone, code));
            }));
        }
        go.countDown();

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertThat(statuses.stream().filter(code200 -> code200 == 200).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(other -> other != 200)).containsOnly(401);
        assertThat(jdbcClient.sql("SELECT count(*) FROM app_user WHERE patient_id = :id").param("id", patientId)
                .query(Long.class).single()).isEqualTo(1);
    }
}
