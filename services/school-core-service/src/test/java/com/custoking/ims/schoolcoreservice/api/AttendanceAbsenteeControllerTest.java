package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.absentee.AbsenteeDeliveryProperties;
import com.custoking.ims.schoolcoreservice.persistence.AttendanceReadRepository;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantContextFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP-level contract of {@code GET /attendance/absentees}, {@code GET /attendance/exceptions} and
 * {@code POST /attendance/absentees/notify}: who may call them, where the school scope and the actor
 * come from, how the optional class/section filters reach the repository, and the alert channel and
 * delivery mode each response reports. The repository is mocked; the real
 * {@link TenantContextFilter} populates {@link TenantContext} from the gateway headers.
 */
class AttendanceAbsenteeControllerTest {

    private static final String TOKEN = "attendance-token";

    private final AttendanceReadRepository attendance = mock(AttendanceReadRepository.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new AttendanceReadController(attendance, TOKEN))
            .addFilters(new TenantContextFilter())
            .build();

    @AfterEach
    void clearContext() { TenantContext.clear(); }

    // ── POST /absentees/notify ──────────────────────────────────────────────────

    @Test
    void notify_stampsTheActorFromTheAuthenticatedUser_andIgnoresAnyActorInTheBody() throws Exception {
        when(attendance.notifyAbsentees(LocalDate.parse("2026-04-06"), "c1", null, 10L, 42L))
                .thenReturn(Map.of("queued", 1));

        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        // A client trying to attribute the action to someone else.
                        .content("{\"date\":\"2026-04-06\",\"classId\":\"c1\",\"actorId\":999,\"queuedBy\":999,\"userId\":999}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queued").value(1));

        verify(attendance).notifyAbsentees(LocalDate.parse("2026-04-06"), "c1", null, 10L, 42L);
        verify(attendance, never()).notifyAbsentees(any(), any(), any(), any(), eq(999L));
    }

    @Test
    void notify_classIdAlone_reachesTheRepositoryWithANullSection() throws Exception {
        when(attendance.notifyAbsentees(any(), eq("c1"), isNull(), eq(10L), eq(42L))).thenReturn(Map.of("queued", 0));

        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\",\"classId\":\"c1\"}"))
                .andExpect(status().isOk());

        verify(attendance).notifyAbsentees(LocalDate.parse("2026-04-06"), "c1", null, 10L, 42L);
    }

    @Test
    void notify_requiresAttendanceManage_notJustRead() throws Exception {
        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "TEACHER")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\"}"))
                .andExpect(status().isForbidden());

        verify(attendance, never()).notifyAbsentees(any(), any(), any(), any(), any());
    }

    @Test
    void notify_crossTenantSchoolIdInTheBody_isForbidden() throws Exception {
        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\",\"schoolId\":99}"))
                .andExpect(status().isForbidden());

        verify(attendance, never()).notifyAbsentees(any(), any(), any(), any(), any());
    }

    @Test
    void notify_superadmin_mayTargetAnySchool_andStillCarriesItsOwnUserId() throws Exception {
        when(attendance.notifyAbsentees(LocalDate.parse("2026-04-06"), null, "s9", 99L, 1L))
                .thenReturn(Map.of("queued", 3));

        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "1")
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN").header("X-Authenticated-Permissions", com.custoking.ims.schoolcoreservice.security.OperatorAdminTestPermissions.CSV)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\",\"sectionId\":\"s9\",\"schoolId\":99}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queued").value(3));
    }

    @Test
    void notify_blankDate_defaultsToToday() throws Exception {
        when(attendance.notifyAbsentees(eq(LocalDate.now()), isNull(), isNull(), eq(10L), eq(42L)))
                .thenReturn(Map.of("queued", 0));

        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"  \"}"))
                .andExpect(status().isOk());

        verify(attendance).notifyAbsentees(LocalDate.now(), null, null, 10L, 42L);
    }

    @Test
    void notify_unparseableDate_isABadRequest_notAServerError() throws Exception {
        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"06/04/2026\"}"))
                .andExpect(status().isBadRequest());

        verify(attendance, never()).notifyAbsentees(any(), any(), any(), any(), any());
    }

    @Test
    void notify_withoutTheServiceToken_isUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\"}"))
                .andExpect(status().isUnauthorized());

        verify(attendance, never()).notifyAbsentees(any(), any(), any(), any(), any());
    }

    // ── GET /absentees ──────────────────────────────────────────────────────────

    @Test
    void absentees_classIdAlone_isPassedThroughWithANullSection() throws Exception {
        when(attendance.absentees(LocalDate.parse("2026-04-06"), "c1", null, 10L))
                .thenReturn(Map.of("totalAbsent", 2));

        mvc.perform(get("/api/v1/attendance/absentees")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "TEACHER")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .param("date", "2026-04-06")
                        .param("classId", "c1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAbsent").value(2));

        verify(attendance).absentees(LocalDate.parse("2026-04-06"), "c1", null, 10L);
    }

    @Test
    void absentees_crossTenantSchoolIdParam_isForbidden() throws Exception {
        mvc.perform(get("/api/v1/attendance/absentees")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .param("date", "2026-04-06")
                        .param("schoolId", "99"))
                .andExpect(status().isForbidden());

        verify(attendance, never()).absentees(any(), any(), any(), any());
    }

    @Test
    void absentees_requiresAttendanceRead() throws Exception {
        mvc.perform(get("/api/v1/attendance/absentees")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-Role", "STAFF")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "fee:read")
                        .param("date", "2026-04-06"))
                .andExpect(status().isForbidden());

        verify(attendance, never()).absentees(any(), any(), any(), any());
    }

    @Test
    void absentees_dateIsMandatory() throws Exception {
        mvc.perform(get("/api/v1/attendance/absentees")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-Role", "OPERATOR_SUPERADMIN").header("X-Authenticated-Permissions", com.custoking.ims.schoolcoreservice.security.OperatorAdminTestPermissions.CSV))
                .andExpect(status().isBadRequest());
    }

    // ── Channel and delivery mode ───────────────────────────────────────────────
    // The Exceptions screen tells staff that absence alerts go on WhatsApp and, unless parents really
    // receive them, that no parent does. Both facts come from these three responses. Live mode alone is
    // not enough: platform-service still refuses live sends, so LIVE also needs parents-receive=true.

    @ParameterizedTest(name = "mode {0}, parents-receive {1} is reported as {2}")
    @CsvSource({"dry-run, false, DRY_RUN", "dry-run, true, DRY_RUN", "live, false, DRY_RUN", "live, true, LIVE"})
    void exceptions_reportTheWhatsAppChannelAndTheDeliveryMode(String mode, boolean parentsReceive, String reported) throws Exception {
        when(attendance.exceptions(LocalDate.parse("2026-04-06"), null, null, 10L))
                .thenReturn(Map.of("totalExceptions", 2, "queuedCount", 1));

        mvcWithDeliveryMode(mode, parentsReceive).perform(get("/api/v1/attendance/exceptions")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .param("date", "2026-04-06"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalExceptions").value(2))
                .andExpect(jsonPath("$.queuedCount").value(1))
                .andExpect(jsonPath("$.channel").value("WHATSAPP"))
                .andExpect(jsonPath("$.deliveryMode").value(reported));
    }

    @ParameterizedTest(name = "mode {0}, parents-receive {1} is reported as {2}")
    @CsvSource({"dry-run, false, DRY_RUN", "dry-run, true, DRY_RUN", "live, false, DRY_RUN", "live, true, LIVE"})
    void absentees_reportTheWhatsAppChannelAndTheDeliveryMode(String mode, boolean parentsReceive, String reported) throws Exception {
        when(attendance.absentees(LocalDate.parse("2026-04-06"), "c1", null, 10L))
                .thenReturn(Map.of("totalAbsent", 2));

        mvcWithDeliveryMode(mode, parentsReceive).perform(get("/api/v1/attendance/absentees")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "TEACHER")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .param("date", "2026-04-06")
                        .param("classId", "c1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAbsent").value(2))
                .andExpect(jsonPath("$.channel").value("WHATSAPP"))
                .andExpect(jsonPath("$.deliveryMode").value(reported));
    }

    @ParameterizedTest(name = "mode {0}, parents-receive {1} is reported as {2}")
    @CsvSource({"dry-run, false, DRY_RUN", "dry-run, true, DRY_RUN", "live, false, DRY_RUN", "live, true, LIVE"})
    void notify_reportsTheWhatsAppChannelAndTheDeliveryMode(String mode, boolean parentsReceive, String reported) throws Exception {
        when(attendance.notifyAbsentees(LocalDate.parse("2026-04-06"), null, null, 10L, 42L))
                .thenReturn(Map.of("queued", 2, "skippedNoContact", 0, "skippedAlreadyQueued", 1));

        mvcWithDeliveryMode(mode, parentsReceive).perform(post("/api/v1/attendance/absentees/notify")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-User-Id", "42")
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:manage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-04-06\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queued").value(2))
                .andExpect(jsonPath("$.skippedAlreadyQueued").value(1))
                .andExpect(jsonPath("$.channel").value("WHATSAPP"))
                .andExpect(jsonPath("$.deliveryMode").value(reported));
    }

    @Test
    void withoutDeliveryConfiguration_theModeIsReportedAsDryRun() throws Exception {
        // The two-argument constructor has no delivery configuration; nothing can send without it.
        when(attendance.exceptions(LocalDate.parse("2026-04-06"), null, null, 10L)).thenReturn(Map.of());

        mvc.perform(get("/api/v1/attendance/exceptions")
                        .header("X-Attendance-Service-Token", TOKEN)
                        .header("X-Authenticated-Role", "ADMIN")
                        .header("X-Authenticated-School-Id", "10")
                        .header("X-Authenticated-Permissions", "attendance:read")
                        .param("date", "2026-04-06"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("WHATSAPP"))
                .andExpect(jsonPath("$.deliveryMode").value("DRY_RUN"));
    }

    private MockMvc mvcWithDeliveryMode(String mode, boolean parentsReceive) {
        AbsenteeDeliveryProperties delivery = new AbsenteeDeliveryProperties();
        delivery.setMode(mode);
        delivery.setParentsReceive(parentsReceive);
        return MockMvcBuilders
                .standaloneSetup(new AttendanceReadController(attendance, null, delivery, TOKEN))
                .addFilters(new TenantContextFilter())
                .build();
    }
}
