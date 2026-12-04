package swiftdrop.backend.courier;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CourierRepositoryTest {
    @Test void detailLookupScopesIdentityAndLocksOnlyDelivery() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("courier-a"), eq(9L))).thenReturn(List.of());
        var repository = new CourierRepository(jdbc);
        assertThrows(CourierException.class, () -> repository.get("courier-a", 9, true));
        verify(jdbc).query(argThat(sql -> sql.contains("c.user_subject=? AND d.id=?") && sql.endsWith("FOR UPDATE OF d")), any(RowMapper.class), eq("courier-a"), eq(9L));
    }
    @Test void listScopesIdentityAndSriLankaCompletionDate() {
        var jdbc = mock(JdbcTemplate.class); var repository = new CourierRepository(jdbc);
        var date = LocalDate.of(2026, 11, 12);
        repository.list("courier-b", date);
        verify(jdbc).query(argThat(sql -> sql.contains("c.user_subject=?") && sql.contains("AT TIME ZONE 'Asia/Colombo'")), any(RowMapper.class), eq("courier-b"), eq(date), eq(date));
    }
}
