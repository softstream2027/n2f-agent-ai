package com.softstream.n2f.agent.telegram;

import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Association Telegram ID -> employe Axelor, geree par l'administrateur (jamais par le contenu d'un message), et
 * deduplication des updates (Telegram renvoie un update si la reponse HTTP tarde).
 */
@Component
@TelegramEnabled
public class TelegramLinkStore {

  public record Link(long telegramUserId, long employeeId, String label, boolean active) {}

  private static final RowMapper<Link> MAPPER =
      (rs, i) ->
          new Link(
              rs.getLong("telegram_user_id"),
              rs.getLong("employee_id"),
              rs.getString("label"),
              rs.getBoolean("active"));

  private final JdbcClient jdbc;
  private final AtomicInteger deliveries = new AtomicInteger();

  public TelegramLinkStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @PostConstruct
  void init() {
    jdbc.sql(
            """
            CREATE TABLE IF NOT EXISTS telegram_link (
              telegram_user_id BIGINT PRIMARY KEY,
              employee_id BIGINT NOT NULL,
              label VARCHAR(100),
              active BOOLEAN NOT NULL DEFAULT TRUE,
              created_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """)
        .update();
    jdbc.sql(
            """
            CREATE TABLE IF NOT EXISTS telegram_update (
              update_id BIGINT PRIMARY KEY,
              received_at TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """)
        .update();
  }

  public Optional<Link> find(long telegramUserId) {
    return jdbc.sql(
            "SELECT telegram_user_id, employee_id, label, active FROM telegram_link"
                + " WHERE telegram_user_id = :id AND active")
        .param("id", telegramUserId)
        .query(MAPPER)
        .optional();
  }

  public List<Link> list() {
    return jdbc.sql("SELECT telegram_user_id, employee_id, label, active FROM telegram_link ORDER BY created_at")
        .query(MAPPER)
        .list();
  }

  public void upsert(long telegramUserId, long employeeId, String label) {
    jdbc.sql(
            """
            INSERT INTO telegram_link (telegram_user_id, employee_id, label, active)
            VALUES (:tg, :emp, :label, TRUE)
            ON CONFLICT (telegram_user_id)
            DO UPDATE SET employee_id = EXCLUDED.employee_id, label = EXCLUDED.label, active = TRUE
            """)
        .param("tg", telegramUserId)
        .param("emp", employeeId)
        .param("label", label)
        .update();
  }

  public boolean delete(long telegramUserId) {
    return jdbc.sql("DELETE FROM telegram_link WHERE telegram_user_id = :id").param("id", telegramUserId).update() > 0;
  }

  /** true la premiere fois qu'un update est vu, false pour un renvoi. */
  public boolean firstDelivery(long updateId) {
    int inserted =
        jdbc.sql("INSERT INTO telegram_update (update_id) VALUES (:id) ON CONFLICT DO NOTHING")
            .param("id", updateId)
            .update();
    if (deliveries.incrementAndGet() % 200 == 0) {
      jdbc.sql("DELETE FROM telegram_update WHERE received_at < now() - interval '2 days'").update();
    }
    return inserted == 1;
  }
}
