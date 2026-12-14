package com.erhms.workspace;

import com.erhms.role.entity.Role;
import com.erhms.user.entity.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;


@ExtendWith(MockitoExtension.class)
class StudentCourseRetakeTest {

    @Mock
    WorkflowData data;              

    @Mock
    JdbcTemplate jdbc;             

    @Mock
    TrainingWorkflows training;

    @Mock
    RetakeContractService contracts; 

    CourseRetakeService service;        
    RetakeContractService contractService; 

    User student;

    final UUID offerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    final UUID originalContractId = UUID.fromString("22222222-2222-2222-2222-222222222222");
    final UUID originalClassId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    final UUID newClassId = UUID.fromString("44444444-4444-4444-4444-444444444444");
    final UUID courseId = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @BeforeEach
    void setUp() {
       
        ReflectionTestUtils.setField(data, "jdbc", jdbc);
        service = new CourseRetakeService(data, training, contracts);
        contractService = new RetakeContractService(data, new ObjectMapper());

        student = userWithRole(101L, Role.STUDENT, "Học viên");
        student.accountEnabled = true;
        student.accountLocked = false;
    }

    private static User userWithRole(long id, String code, String name) {
        User user = new User();
        user.id = id;
        user.role = new Role(code, name);
        return user;
    }

    
    private Map<String, Object> offer(UUID retakeContractId) {
        Map<String, Object> offer = new HashMap<>();
        offer.put("id", offerId);
        offer.put("studentId", 101L);
        offer.put("originalTuition", new BigDecimal("10000000"));
        offer.put("retakeTuition", new BigDecimal("7000000"));
        offer.put("originalContractId", originalContractId);
        offer.put("retakeContractId", retakeContractId);
        offer.put("originalClassId", originalClassId);
        offer.put("courseName", "Lập trình Java");
        return offer;
    }

    
    private Map<String, Object> sourceContract() {
        Map<String, Object> source = new HashMap<>();
        source.put("id", originalContractId);
        source.put("code", "HD-2026-001");
        source.put("studentId", 101L);
        source.put("courseId", courseId);
        source.put("templateData", "{\"studentName\":\"Nguyễn Văn A\"}");
        return source;
    }

   

    @Test
    @DisplayName("UTCID049 - STUDENT id=101: xem danh sách đề nghị học lại của mình, chỉ đọc (canWrite=false)")
    void utcid049_listOwnOffers() {
        List<Map<String, Object>> items = List.of(offer(null));
        when(data.rows(contains("WHERE o.student_id=?"), eq(101L))).thenReturn(items);

        Map<String, Object> result = service.view(null, student);

        assertEquals("retakes", result.get("resource"));
        assertEquals(items, result.get("items"));
        assertEquals(false, result.get("canWrite"));
    }

    @Test
    @DisplayName("UTCID050 - STUDENT id=101: xem chi tiết đề nghị còn mở, có lớp trống -> retakePercent=70, canWrite=true")
    void utcid050_viewOpenOfferWithClass() {
        Map<String, Object> source = sourceContract();
        List<Map<String, Object>> classes = List.of(Map.of("id", newClassId, "name", "JAVA-K2"));
        when(data.one(contains("FROM course_retake_offers o"), eq(offerId), eq(101L))).thenReturn(offer(null));
        when(data.one(startsWith("SELECT * FROM training_contracts"), eq(originalContractId))).thenReturn(source);
        when(contracts.classes(source, originalClassId, 101L)).thenReturn(classes);

        Map<String, Object> result = service.view(offerId.toString(), student);

        @SuppressWarnings("unchecked")
        Map<String, Object> record = (Map<String, Object>) result.get("record");
        @SuppressWarnings("unchecked")
        Map<String, Object> related = (Map<String, Object>) result.get("related");
        assertEquals(70, record.get("retakePercent"));
        assertEquals(new BigDecimal("7000000"), record.get("retakeTuition"));
        assertEquals(classes, related.get("classes"));
        assertEquals(true, result.get("canWrite"));
    }

    @Test
    @DisplayName("UTCID051 - STUDENT id=101: đề nghị còn mở nhưng không còn lớp trống -> canWrite=false")
    void utcid051_viewOpenOfferWithoutClass() {
        Map<String, Object> source = sourceContract();
        when(data.one(contains("FROM course_retake_offers o"), eq(offerId), eq(101L))).thenReturn(offer(null));
        when(data.one(startsWith("SELECT * FROM training_contracts"), eq(originalContractId))).thenReturn(source);
        when(contracts.classes(source, originalClassId, 101L)).thenReturn(List.of());

        Map<String, Object> result = service.view(offerId.toString(), student);

        assertEquals(false, result.get("canWrite"));
    }

    @Test
    @DisplayName("UTCID052 - LECTURER: không phải học viên thì bị từ chối (AccessDeniedException)")
    void utcid052_nonStudentDenied() {
        User lecturer = userWithRole(201L, Role.LECTURER, "Giảng viên");

        AccessDeniedException error = assertThrows(AccessDeniedException.class, () -> service.view(null, lecturer));

        assertEquals("Bạn chỉ được xem, không có quyền thực hiện thao tác này", error.getMessage());
        verifyNoInteractions(data, contracts, training);
    }

    @Test
    @DisplayName("UTCID053 - STUDENT id=101: xem đề nghị của học viên khác -> WorkflowException NOT_FOUND (ẩn đề nghị)")
    void utcid053_otherStudentsOfferHidden() {
        when(data.one(contains("FROM course_retake_offers o"), eq(offerId), eq(101L))).thenThrow(WorkflowData.missing());

        WorkflowException error = assertThrows(WorkflowException.class,
                () -> service.view(offerId.toString(), student));

        assertEquals(HttpStatus.NOT_FOUND, error.status);
        assertEquals("NOT_FOUND", error.code);
        assertEquals("Không tìm thấy dữ liệu trong phạm vi được giao", error.getMessage());
        verify(contracts, never()).classes(any(), any(), eq(101L));
    }

    @Test
    @DisplayName("UTCID054 - STUDENT id=101: accepted=true, chọn lớp mới -> tạo hợp đồng học lại 7.000.000, mở TuitionDetail_Student")
    void utcid054_registerSuccess() {
        Map<String, Object> source = sourceContract();
        UUID newContract = UUID.fromString("66666666-6666-6666-6666-666666666666");
        when(data.one(startsWith("SELECT id FROM course_retake_offers"), eq(offerId), eq(101L)))
                .thenReturn(Map.of("id", offerId));
        when(data.one(contains("FROM course_retake_offers o"), eq(offerId), eq(101L))).thenReturn(offer(null));
        when(data.one(startsWith("SELECT * FROM training_contracts"), eq(originalContractId))).thenReturn(source);
        when(contracts.create(source, originalClassId, newClassId, offerId, new BigDecimal("7000000"), student))
                .thenReturn(newContract);

        Map<String, Object> input = new HashMap<>();
        input.put("accepted", true);
        input.put("classId", newClassId.toString());
        Map<String, Object> result = service.register(offerId.toString(), input, student);

        assertEquals("TuitionDetail_Student", result.get("screen"));
        assertEquals(newContract.toString(), result.get("id"));
        assertEquals("Đã đăng ký học lại. Bạn có thể xem hợp đồng mới và nộp học phí.", result.get("notice"));
     
        verify(jdbc).update(startsWith("UPDATE course_retake_offers SET new_contract_id"), eq(newContract), eq(offerId));
    }

    @Test
    @DisplayName("UTCID055 - STUDENT id=101: accepted=false -> WorkflowException accepted, không tạo hợp đồng")
    void utcid055_registerNotAccepted() {
        when(data.one(startsWith("SELECT id FROM course_retake_offers"), eq(offerId), eq(101L)))
                .thenReturn(Map.of("id", offerId));
        when(data.one(contains("FROM course_retake_offers o"), eq(offerId), eq(101L))).thenReturn(offer(null));

        Map<String, Object> input = new HashMap<>();
        input.put("accepted", false);
        input.put("classId", newClassId.toString());
        WorkflowException error = assertThrows(WorkflowException.class,
                () -> service.register(offerId.toString(), input, student));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("Xác nhận đồng ý với nội dung hợp đồng học lại trước khi đăng ký", error.getMessage());
        assertEquals(error.getMessage(), error.fields.get("accepted"));
        verify(contracts, never()).create(any(), any(), any(), any(), any(), any());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    
    private void stubEligibleClass(long occupied) {
        when(data.one(startsWith("SELECT user_id FROM m_user"), eq(101L))).thenReturn(Map.of("userId", 101L));
        when(data.one(startsWith("SELECT id FROM training_classes"), eq(newClassId))).thenReturn(Map.of("id", newClassId));
        when(data.rows(contains("cl.id=?"), eq(courseId), eq(originalClassId), any(LocalDate.class), eq(101L), eq(101L), eq(newClassId)))
                .thenReturn(List.of(Map.of("id", newClassId, "startsOn", "2027-01-05", "endsOn", "2027-04-05", "capacity", 30)));
        when(data.count(contains("FROM training_contracts c WHERE c.class_id=?"), eq(newClassId))).thenReturn(occupied);
        when(data.count(contains("FROM training_enrollments e"), eq(newClassId))).thenReturn(0L);
    }

    private void assertNoContractInserted() {
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("UTCID056 - STUDENT id=101: lớp mới hợp lệ còn 10/30 chỗ -> tạo hợp đồng SIGNED HD-HL-*, RETAKE_ACCEPTANCE, 7.000.000")
    void utcid056_createSignedRetakeContract() {
        stubEligibleClass(10);

        UUID id = contractService.create(sourceContract(), originalClassId, newClassId, offerId,
                new BigDecimal("7000000"), student);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(sql.capture(), args.capture());
        Object[] values = args.getValue();
        assertTrue(sql.getValue().contains("'SIGNED'"));
        assertTrue(sql.getValue().contains("'RETAKE_ACCEPTANCE'"));
        assertEquals(id, values[0]);
        assertTrue(((String) values[1]).startsWith("HD-HL-"));
        assertEquals(courseId, values[2]);
        assertEquals(newClassId, values[3]);
        assertEquals(new BigDecimal("7000000"), values[4]);
        assertEquals(101L, values[5]);
        assertTrue(((String) values[8]).contains("\"studentName\":\"Nguyễn Văn A\""));
        assertEquals(originalContractId, values[values.length - 1]);
    }

    @Test
    @DisplayName("UTCID057 - Biên: lớp mới đã đủ 30/30 chỗ -> WorkflowException classId, không insert")
    void utcid057_fullClassRejected() {
        stubEligibleClass(30);

        WorkflowException error = assertThrows(WorkflowException.class, () -> contractService.create(
                sourceContract(), originalClassId, newClassId, offerId, new BigDecimal("7000000"), student));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("Lớp đã hết chỗ hoặc lịch lớp vừa thay đổi. Chọn một lớp học lại còn chỗ.", error.fields.get("classId"));
        assertNoContractInserted();
    }

    @Test
    @DisplayName("UTCID058 - STUDENT id=101: chọn lại đúng lớp cũ -> WorkflowException classId (phải chọn lớp khác)")
    void utcid058_sameClassRejected() {
        WorkflowException error = assertThrows(WorkflowException.class, () -> contractService.create(
                sourceContract(), originalClassId, originalClassId, offerId, new BigDecimal("7000000"), student));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("Chọn lớp học lại khác lớp cũ.", error.fields.get("classId"));
        verify(data, never()).one(startsWith("SELECT user_id FROM m_user"), any(Object[].class));
        assertNoContractInserted();
    }

    @Test
    @DisplayName("UTCID059 - MANAGER: không phải học viên thì không được tạo hợp đồng học lại (AccessDeniedException)")
    void utcid059_nonStudentDenied() {
        User manager = userWithRole(601L, Role.MANAGER, "Quản lý");

        assertThrows(AccessDeniedException.class, () -> contractService.create(
                sourceContract(), originalClassId, newClassId, offerId, new BigDecimal("7000000"), manager));

        verifyNoInteractions(data, jdbc);
    }

    @Test
    @DisplayName("UTCID060 - STUDENT id=101: lớp mới không còn đủ điều kiện (lịch vừa đổi) -> WorkflowException classId")
    void utcid060_ineligibleClassRejected() {
        when(data.one(startsWith("SELECT user_id FROM m_user"), eq(101L))).thenReturn(Map.of("userId", 101L));
        when(data.one(startsWith("SELECT id FROM training_classes"), eq(newClassId))).thenReturn(Map.of("id", newClassId));
        when(data.rows(contains("cl.id=?"), eq(courseId), eq(originalClassId), any(LocalDate.class), eq(101L), eq(101L), eq(newClassId)))
                .thenReturn(List.of());

        WorkflowException error = assertThrows(WorkflowException.class, () -> contractService.create(
                sourceContract(), originalClassId, newClassId, offerId, new BigDecimal("7000000"), student));

        assertEquals(HttpStatus.BAD_REQUEST, error.status);
        assertEquals("Lớp đã hết chỗ hoặc lịch lớp vừa thay đổi. Chọn một lớp học lại còn chỗ.", error.fields.get("classId"));
        assertNoContractInserted();
    }

    @Test
    @DisplayName("UTCID061 - STUDENT id=101 bị khóa -> WorkflowException NOT_FOUND, không tạo hợp đồng")
    void utcid061_lockedAccountRejected() {
        student.accountLocked = true;
        
        when(data.one(startsWith("SELECT user_id FROM m_user"), eq(101L))).thenThrow(WorkflowData.missing());

        WorkflowException error = assertThrows(WorkflowException.class, () -> contractService.create(
                sourceContract(), originalClassId, newClassId, offerId, new BigDecimal("7000000"), student));

        assertEquals(HttpStatus.NOT_FOUND, error.status);
        assertEquals("NOT_FOUND", error.code);
        verify(data, never()).one(startsWith("SELECT id FROM training_classes"), any(Object[].class));
        assertNoContractInserted();
    }
}
