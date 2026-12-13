package vn.weathergis.chat.ratelimit;

import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.weathergis.chat.exception.ChatRateLimitedException;
import vn.weathergis.chat.exception.ChatRateLimiterUnavailableException;

@Component
public class DailyChatQuota {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DailyChatQuota(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void acquire(int limit) {
        var now = clock.instant().atZone(ZONE);
        var today = now.toLocalDate();
        int rows;
        try {
            rows =
                    jdbc.update(
                            """
                    INSERT INTO chat_daily_quota (quota_date, questions) VALUES (?, 1)
                    ON CONFLICT (quota_date) DO UPDATE SET questions = chat_daily_quota.questions + 1
                    WHERE chat_daily_quota.questions < ?
                    """,
                            Date.valueOf(today),
                            limit);
        } catch (DataAccessException unavailable) {
            throw new ChatRateLimiterUnavailableException();
        }
        if (rows == 0) {
            long seconds = Duration.between(now, today.plusDays(1).atStartOfDay(ZONE)).toSeconds();
            throw new ChatRateLimitedException(
                    "site", Math.max(1, seconds + (now.getNano() == 0 ? 0 : 1)));
        }
    }
}
