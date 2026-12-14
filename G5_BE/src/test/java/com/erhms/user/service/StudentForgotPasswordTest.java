package com.erhms.user.service;

import com.erhms.role.entity.Role;
import com.erhms.user.entity.User;
import com.erhms.user.recovery.PasswordResetException;
import com.erhms.user.recovery.PasswordResetInput;
import com.erhms.user.recovery.PasswordResetMailer;
import com.erhms.user.recovery.PasswordResetService;
import com.erhms.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;


@ExtendWith(MockitoExtension.class)
class StudentForgotPasswordTest {

    static final String EMAIL = "hocvien101@erhms.vn";
    static final String RESET_TOKEN = "TOKEN_DAT_LAI_MAT_KHAU";
    static final String IP = "203.0.113.10";
    static final String GENERIC_MESSAGE =
            "Nếu email đã được đăng ký và có thể sử dụng, bạn sẽ nhận được mã xác nhận gồm 6 số.";

    @Mock
    JdbcTemplate jdbc;

    @Mock
    UserRepository users;

    @Mock
    PasswordEncoder encoder;

    @Mock
    PasswordResetMailer mailer;

    @Mock
    ApplicationEventPublisher publisher;

    @InjectMocks
    PasswordResetService service;

    User student;

    final UUID challengeId = UUID.fromString("77777777-7777-7777-7777-777777777777");

    @BeforeEach
    void setUp() {
        Role studentRole = new Role(Role.STUDENT, "Học viên");
        studentRole.id = 3L; 

        student = new User();
        student.id = 101L;
        student.email = EMAIL;
        student.role = studentRole;
        student.accountEnabled = true;
        student.accountLocked = false;
        student.passwordHash = "HASH_CU";
        student.credentialsVersion = 0;
    }

   
    static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    static Timestamp inSeconds(long seconds) {
        return Timestamp.from(Instant.now().plusSeconds(seconds));
    }

    private void stubChallenge(String email, Map<String, Object> row) throws Exception {
        when(jdbc.queryForList(startsWith("SELECT * FROM password_reset_challenges"), eq(sha256(email))))
                .thenReturn(row == null ? List.of() : List.of(row));
    }

    
    private void stubIpWindowFree() throws Exception {
        when(jdbc.queryForMap(contains("password_reset_rate_limits"), eq(sha256(IP))))
                .thenReturn(Map.of("window_at", inSeconds(0), "request_count", 0));
    }

    private void stubStudentLookup() {
        when(jdbc.queryForList(contains("FROM m_user"), eq(EMAIL))).thenReturn(List.of(Map.of("user_id", 101L)));
        when(users.findForUpdateById(101L)).thenReturn(Optional.of(student));
    }

    
    private Map<String, Object> codeChallenge(int attempts) {
        Map<String, Object> row = new HashMap<>();
        row.put("user_id", 101L);
        row.put("challenge_id", challengeId);
        row.put("consumed", false);
        row.put("code_hash", "HASH_MA_123456");
        row.put("code_expires_at", inSeconds(600));
        row.put("requested_at", inSeconds(-30));
        row.put("credentials_version", 0L);
        row.put("password_snapshot", "HASH_CU");
        row.put("attempts", attempts);
        return row;
    }

   
    private Map<String, Object> verifiedChallenge(Timestamp tokenExpiresAt) throws Exception {
        Map<String, Object> row = new HashMap<>();
        row.put("user_id", 101L);
        row.put("challenge_id", challengeId);
        row.put("consumed", false);
        row.put("token_hash", sha256(RESET_TOKEN));
        row.put("token_expires_at", tokenExpiresAt);
        row.put("credentials_version", 0L);
        row.put("password_snapshot", "HASH_CU");
        row.put("attempts", 0);
        return row;
    }

    private void stubCompleteLocks(Map<String, Object> row) throws Exception {
        when(jdbc.queryForList(startsWith("SELECT user_id FROM password_reset_challenges"), eq(sha256(EMAIL))))
                .thenReturn(List.of(Map.of("user_id", 101L)));
        when(users.findForUpdateById(101L)).thenReturn(Optional.of(student));
        stubChallenge(EMAIL, row);
    }

   

    @Test
    @DisplayName("UTCID022 - STUDENT id=101: email đã đăng ký (chữ hoa, khoảng trắng) -> gửi mã, challenge gắn user 101")
    void utcid022_requestSendsCodeToStudent() throws Exception {
        stubIpWindowFree();
        stubStudentLookup();
        Map<String, Object> fresh = new HashMap<>();
        fresh.put("request_count", 0);
        stubChallenge(EMAIL, fresh);
        when(encoder.encode(anyString())).thenReturn("HASH_MA");

        Map<String, Object> result = service.request(new PasswordResetInput.Request("  HocVien101@ERHMS.vn  "), IP);

        assertEquals(GENERIC_MESSAGE, result.get("message"));
        assertEquals(600, result.get("expiresInSeconds"));
       
        verify(jdbc).update(startsWith("UPDATE password_reset_challenges SET user_id=?"), eq(101L), any(UUID.class),
                eq("HASH_MA"), any(), any(), any(), eq(1), eq("HASH_CU"), eq(0L), eq(sha256(EMAIL)));
        
        ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
        verify(encoder).encode(raw.capture());
        assertTrue(raw.getValue().matches("[0-9]{6}[0-9a-f-]{36}"));
     
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("UTCID023 - Email chưa đăng ký: vẫn trả thông báo chung, không có người nhận mail (không lộ tài khoản)")
    void utcid023_unknownEmailSameMessage() throws Exception {
        String unknown = "khongtontai@erhms.vn";
        stubIpWindowFree();
        when(jdbc.queryForList(contains("FROM m_user"), eq(unknown))).thenReturn(List.of());
        Map<String, Object> fresh = new HashMap<>();
        fresh.put("request_count", 0);
        stubChallenge(unknown, fresh);
        when(encoder.encode(anyString())).thenReturn("HASH_MA");

        Map<String, Object> result = service.request(new PasswordResetInput.Request(unknown), IP);

        assertEquals(GENERIC_MESSAGE, result.get("message"));
        verify(users, never()).findForUpdateById(anyLong());
        verify(jdbc).update(startsWith("UPDATE password_reset_challenges SET user_id=?"), eq(null), any(UUID.class),
                eq("HASH_MA"), any(), any(), any(), eq(1), eq(null), eq(null), eq(sha256(unknown)));
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("UTCID024 - STUDENT id=101: yêu cầu lại sau 10 giây -> RESET_RATE_LIMITED (429)")
    void utcid024_resendWithin60Seconds() throws Exception {
        stubIpWindowFree();
        stubStudentLookup();
        Map<String, Object> row = codeChallenge(0);
        row.put("requested_at", inSeconds(-10));
        row.put("request_window_at", inSeconds(-10));
        row.put("request_count", 1);
        stubChallenge(EMAIL, row);

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.request(new PasswordResetInput.Request(EMAIL), IP));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.status);
        assertEquals("RESET_RATE_LIMITED", error.code);
        assertTrue(error.retryAfterSeconds > 0 && error.retryAfterSeconds <= 51);
        verify(encoder, never()).encode(anyString());
        verifyNoInteractions(publisher);
    }

    @Test
    @DisplayName("UTCID025 - Biên: STUDENT id=101 đã yêu cầu 5 lần trong giờ -> lần thứ 6 bị RESET_RATE_LIMITED (429)")
    void utcid025_sixthRequestInHour() throws Exception {
        stubIpWindowFree();
        stubStudentLookup();
        Map<String, Object> row = codeChallenge(0);
        row.put("requested_at", inSeconds(-120));
        row.put("request_window_at", inSeconds(-1200));
        row.put("request_count", 5);
        stubChallenge(EMAIL, row);

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.request(new PasswordResetInput.Request(EMAIL), IP));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.status);
        assertEquals("RESET_RATE_LIMITED", error.code);
        assertEquals("Bạn đã yêu cầu quá nhanh hoặc quá nhiều lần. Vui lòng thử lại sau.", error.getMessage());
        verify(encoder, never()).encode(anyString());
        verifyNoInteractions(publisher);
    }

    @Test
    @DisplayName("UTCID026 - Máy chủ chưa cấu hình mail -> 503, dừng trước khi ghi dữ liệu")
    void utcid026_mailNotConfigured() {
        doThrow(new PasswordResetException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_NOT_CONFIGURED",
                "Chức năng gửi email chưa được cấu hình.", 0)).when(mailer).requireConfigured();

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.request(new PasswordResetInput.Request(EMAIL), IP));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.status);
        assertEquals("MAIL_NOT_CONFIGURED", error.code);
        verifyNoInteractions(jdbc, users, encoder, publisher);
    }

  

    @Test
    @DisplayName("UTCID027 - STUDENT id=101: nhập đúng mã 123456 -> trả resetToken, expiresInSeconds=300")
    void utcid027_verifyCorrectCode() throws Exception {
        stubChallenge(EMAIL, codeChallenge(0));
        when(encoder.matches("123456" + challengeId, "HASH_MA_123456")).thenReturn(true);
        when(users.findWithRoleById(101L)).thenReturn(Optional.of(student));

        Map<String, Object> result = service.verify(new PasswordResetInput.Verify(EMAIL, "123456"));

        String token = (String) result.get("resetToken");
        assertNotNull(token);
        assertEquals(300, result.get("expiresInSeconds"));
        verify(jdbc).update(startsWith("UPDATE password_reset_challenges SET code_hash=NULL,token_hash=?"),
                eq(sha256(token)), any(), eq(sha256(EMAIL)));
    }

    @Test
    @DisplayName("UTCID028 - STUDENT id=101: nhập sai mã -> RESET_CODE_INVALID, attempts=1")
    void utcid028_verifyWrongCode() throws Exception {
        stubChallenge(EMAIL, codeChallenge(0));
        when(encoder.matches("000000" + challengeId, "HASH_MA_123456")).thenReturn(false);
        when(users.findWithRoleById(101L)).thenReturn(Optional.of(student));

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.verify(new PasswordResetInput.Verify(EMAIL, "000000")));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("RESET_CODE_INVALID", error.code);
        assertEquals("Mã xác nhận không đúng hoặc đã được sử dụng.", error.getMessage());
        verify(jdbc).update(startsWith("UPDATE password_reset_challenges SET attempts=?"), eq(1), eq(sha256(EMAIL)));
    }

    @Test
    @DisplayName("UTCID029 - STUDENT id=101: mã đúng nhưng đã hết hạn -> RESET_CODE_EXPIRED")
    void utcid029_verifyExpiredCode() throws Exception {
        Map<String, Object> row = codeChallenge(0);
        row.put("code_expires_at", inSeconds(-1));
        stubChallenge(EMAIL, row);

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.verify(new PasswordResetInput.Verify(EMAIL, "123456")));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("RESET_CODE_EXPIRED", error.code);
        assertEquals("Mã xác nhận đã hết hạn. Vui lòng gửi lại mã.", error.getMessage());
        verify(encoder, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID030 - Biên: đã sai 4 lần, nhập sai lần thứ 5 -> RESET_ATTEMPTS_EXCEEDED (429), khóa mã")
    void utcid030_verifyFifthWrongAttempt() throws Exception {
        stubChallenge(EMAIL, codeChallenge(4));
        when(encoder.matches("000000" + challengeId, "HASH_MA_123456")).thenReturn(false);
        when(users.findWithRoleById(101L)).thenReturn(Optional.of(student));

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.verify(new PasswordResetInput.Verify(EMAIL, "000000")));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.status);
        assertEquals("RESET_ATTEMPTS_EXCEEDED", error.code);
        assertEquals("Bạn đã nhập sai mã 5 lần. Vui lòng yêu cầu mã mới.", error.getMessage());
        verify(jdbc).update(startsWith("UPDATE password_reset_challenges SET attempts=?"), eq(5), eq(sha256(EMAIL)));
    }

    @Test
    @DisplayName("UTCID031 - STUDENT id=101 đổi mật khẩu sau khi gửi mã: mã đúng vẫn bị RESET_CODE_INVALID (mã cũ)")
    void utcid031_verifyStaleCode() throws Exception {
        student.passwordHash = "HASH_DA_DOI"; 
        stubChallenge(EMAIL, codeChallenge(0));
        when(encoder.matches("123456" + challengeId, "HASH_MA_123456")).thenReturn(true);
        when(users.findWithRoleById(101L)).thenReturn(Optional.of(student));

        PasswordResetException error = assertThrows(PasswordResetException.class,
                () -> service.verify(new PasswordResetInput.Verify(EMAIL, "123456")));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("RESET_CODE_INVALID", error.code);
        verify(jdbc, never()).update(contains("token_hash=?"), any(Object[].class));
    }

    

    @Test
    @DisplayName("UTCID032 - STUDENT id=101: token hợp lệ, NewPass@456 -> lưu hash mới, credentialsVersion+1, challenge consumed")
    void utcid032_completeSuccess() throws Exception {
        stubCompleteLocks(verifiedChallenge(inSeconds(300)));
        when(encoder.encode("NewPass@456")).thenReturn("HASH_MOI");

        service.complete(new PasswordResetInput.Complete(EMAIL, RESET_TOKEN, "NewPass@456", "NewPass@456"));

        assertEquals("HASH_MOI", student.passwordHash);
        assertEquals(1, student.credentialsVersion);
        assertEquals(1, student.adminVersion);
        verify(users).saveAndFlush(student);
        verify(jdbc).update(contains("SET consumed=TRUE"), eq(sha256(EMAIL)));
    }

    @Test
    @DisplayName("UTCID033 - Biên: mật khẩu mới 7 ký tự -> RESET_PASSWORD_INVALID, chưa chạm DB")
    void utcid033_completeShortPassword() {
        String newPassword = "Abc@123";
        assertEquals(7, newPassword.length());

        PasswordResetException error = assertThrows(PasswordResetException.class, () -> service.complete(
                new PasswordResetInput.Complete(EMAIL, RESET_TOKEN, newPassword, newPassword)));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("RESET_PASSWORD_INVALID", error.code);
        assertEquals("Mật khẩu mới phải có ít nhất 8 ký tự.", error.fields.get("newPassword"));
        assertEquals("HASH_CU", student.passwordHash);
        verifyNoInteractions(jdbc, users, encoder);
    }

    @Test
    @DisplayName("UTCID034 - STUDENT id=101: resetToken đã hết hạn -> RESET_TOKEN_EXPIRED, không đổi mật khẩu")
    void utcid034_completeExpiredToken() throws Exception {
        stubCompleteLocks(verifiedChallenge(inSeconds(-1)));

        PasswordResetException error = assertThrows(PasswordResetException.class, () -> service.complete(
                new PasswordResetInput.Complete(EMAIL, RESET_TOKEN, "NewPass@456", "NewPass@456")));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("RESET_TOKEN_EXPIRED", error.code);
        assertEquals("Phiên đổi mật khẩu đã hết hạn. Vui lòng yêu cầu mã mới.", error.getMessage());
        assertEquals("HASH_CU", student.passwordHash);
        assertEquals(0, student.credentialsVersion);
        verify(encoder, never()).encode(anyString());
        verify(users, never()).saveAndFlush(any());
    }
}
