package com.erhms.user.service;

import com.erhms.role.entity.Role;
import com.erhms.shared.exception.BusinessException;
import com.erhms.user.dto.PasswordChangeInput;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;


@ExtendWith(MockitoExtension.class) 
class StudentChangePasswordTest {

    
    @Mock
    CurrentUser current;          

    @Mock
    UserRepository users;       

    @Mock
    PasswordEncoder encoder;    

   
    @InjectMocks
    PasswordChangeService service;

    
    User student;

    @BeforeEach 
    void setUp() {
        
        Role studentRole = new Role(Role.STUDENT, "Học viên");

        student = new User();
        student.id = 101L;
        student.role = studentRole;
        student.accountEnabled = true;    
        student.accountLocked = false;    
        student.passwordHash = "HASH_CU"; 

        
        lenient().when(current.getForUpdate()).thenReturn(student);

        
        lenient().when(encoder.matches("MatKhauCu@1", "HASH_CU")).thenReturn(true);
    }

    
    private void assertRejectedBeforeLoadingUser(PasswordChangeInput input, String expectedMessage) {
       
        BusinessException error = assertThrows(BusinessException.class, () -> service.change(input));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);   
        assertEquals(expectedMessage, error.getMessage());    

       
        assertEquals("HASH_CU", student.passwordHash);
        assertEquals(0, student.adminVersion);

        
        verify(current, never()).getForUpdate();
        verify(encoder, never()).encode(anyString());
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID021 - STUDENT id=101: đổi mật khẩu thành công, lưu hash mới, adminVersion+1")
    void utcid021_validInput_changesPassword() {
      
        when(encoder.encode("NewPass@456")).thenReturn("HASH_MOI");
        PasswordChangeInput input = new PasswordChangeInput("MatKhauCu@1", "NewPass@456", "NewPass@456");

        service.change(input); 

      
        assertEquals("HASH_MOI", student.passwordHash); 
        assertEquals(1, student.adminVersion);          
        verify(encoder).matches("MatKhauCu@1", "HASH_CU"); 
        verify(users).saveAndFlush(student);        
    }

    @Test
    @DisplayName("UTCID022 - STUDENT id=101: mật khẩu hiện tại để trống bị từ chối")
    void utcid022_blankOldPassword_isRejected() {
       
        PasswordChangeInput input = new PasswordChangeInput("   ", "NewPass@456", "NewPass@456");

        assertRejectedBeforeLoadingUser(input, "Nhập mật khẩu hiện tại");
    }

    @Test
    @DisplayName("UTCID025 - STUDENT id=101: mật khẩu mới 7 ký tự bị từ chối (tối thiểu 8)")
    void utcid025_newPasswordSevenCharacters_isRejected() {
        
        String oldPassword = "MatKhauCu@1";
        String newPassword = "Abc@123";      
        String confirmPassword = newPassword; 
        assertEquals(7, newPassword.length()); 

        PasswordChangeInput input = new PasswordChangeInput(oldPassword, newPassword, confirmPassword);

       
        BusinessException error = assertThrows(BusinessException.class, () -> service.change(input));

      
        assertEquals(HttpStatus.BAD_REQUEST, error.status);                           
        assertEquals("Mật khẩu mới phải có ít nhất 8 ký tự", error.getMessage());    

     
        assertEquals("HASH_CU", student.passwordHash);
        assertEquals(0, student.adminVersion);

        verify(current, never()).getForUpdate();
        verify(encoder, never()).encode(anyString());
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID026 - STUDENT id=101: biên đúng 8 ký tự được chấp nhận")
    void utcid026_newPasswordEightCharacters_isAccepted() {
        String newPassword = "Abc@1234";        
        assertEquals(8, newPassword.length());
        when(encoder.encode(newPassword)).thenReturn("HASH_8_KY_TU");

        service.change(new PasswordChangeInput("MatKhauCu@1", newPassword, newPassword));

        assertEquals("HASH_8_KY_TU", student.passwordHash);
        assertEquals(1, student.adminVersion);
        verify(users).saveAndFlush(student);
    }

    @Test
    @DisplayName("UTCID027 - STUDENT id=101: mật khẩu xác nhận khác mật khẩu mới bị từ chối")
    void utcid027_confirmMismatch_isRejected() {
        PasswordChangeInput input = new PasswordChangeInput("MatKhauCu@1", "NewPass@456", "NewPass@999");

        assertRejectedBeforeLoadingUser(input, "Mật khẩu xác nhận không khớp với mật khẩu mới");
    }

    @Test
    @DisplayName("UTCID028 - STUDENT id=101: mật khẩu hiện tại sai bị từ chối, không lưu")
    void utcid028_wrongOldPassword_isRejected() {
      
        PasswordChangeInput input = new PasswordChangeInput("SaiMatKhau", "NewPass@456", "NewPass@456");

        BusinessException error = assertThrows(BusinessException.class, () -> service.change(input));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("Mật khẩu hiện tại không đúng", error.getMessage());
        assertEquals("HASH_CU", student.passwordHash);
        assertEquals(0, student.adminVersion);

      
        verify(current).getForUpdate();
        verify(encoder).matches("SaiMatKhau", "HASH_CU");
        
        verify(encoder, never()).encode(anyString());
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID029 - STUDENT id=101: mật khẩu mới 73 byte UTF-8 vượt giới hạn BCrypt 72 byte")
    void utcid029_newPasswordOver72Bytes_isRejected() {
        String newPassword = "A".repeat(73);    
        assertEquals(73, newPassword.getBytes(StandardCharsets.UTF_8).length);
        PasswordChangeInput input = new PasswordChangeInput("MatKhauCu@1", newPassword, newPassword);

        assertRejectedBeforeLoadingUser(input, "Mật khẩu mới không được vượt quá 72 byte UTF-8");
    }
}
