package ru.ticket.legal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import ru.ticket.legal.LegalModels.*;

@Repository
class LegalStore {
    private static final String VERSIONS = """
            SELECT d.id, d.document_type, d.version, d.locale, d.content_hash, d.requires_acceptance,
                   d.published_at, d.effective_at, d.content
            FROM legal_document_versions d
            """;
    private static final String PUBLIC = """
            d.status IN ('PUBLISHED', 'SUPERSEDED') AND d.published_at <= ?
                AND TRIM(d.approval_reference) <> ''
            """;
    private final JdbcTemplate db;

    LegalStore(JdbcTemplate db) { this.db = db; }

    void lockPublication() {
        available(() -> db.queryForObject(
                "SELECT id FROM legal_publication_lock WHERE id = 1 FOR UPDATE", Integer.class));
    }

    List<Document> effective(Type type, Instant now) {
        String sql = "SELECT * FROM (SELECT candidates.*, DENSE_RANK() OVER"
                + " (ORDER BY effective_at DESC, version DESC) AS edition_rank FROM ("
                + VERSIONS + " WHERE " + PUBLIC + """
                AND d.status = 'PUBLISHED' AND d.document_type = ? AND d.effective_at <= ?
                ) candidates) ranked WHERE edition_rank = 1 ORDER BY locale ASC
                """;
        return available(() -> db.query(sql, DOCUMENT, utc(now), type.name(), utc(now)));
    }

    List<Document> byVersion(Type type, String version, Instant now) {
        return available(() -> db.query(VERSIONS + " WHERE " + PUBLIC +
                " AND d.document_type = ? AND d.version = ? ORDER BY d.locale",
                DOCUMENT, utc(now), type.name(), version));
    }

    List<Acceptance> history(String userId) {
        return available(() -> db.query("""
                SELECT d.id, d.document_type, d.version, d.locale, d.content_hash, d.requires_acceptance,
                       d.published_at, d.effective_at, a.accepted_at, a.acceptance_channel
                FROM user_legal_acceptances a
                JOIN legal_document_versions d ON d.id = a.legal_document_version_id
                WHERE a.user_id = ? ORDER BY a.accepted_at DESC, d.id
                """, (row, index) -> new Acceptance(version(row),
                row.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                Channel.valueOf(row.getString("acceptance_channel"))), userId));
    }

    void accept(String userId, Version version, Channel channel, Instant now) {
        available(() -> db.update("""
                INSERT INTO user_legal_acceptances
                (user_id, legal_document_version_id, accepted_at, acceptance_channel)
                VALUES (?, ?, ?, ?)
                """, userId, version.id(), utc(now), channel.name()));
    }

    private static <T> T available(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataAccessException failure) {
            var unavailable = LegalException.unavailable();
            unavailable.initCause(failure);
            throw unavailable;
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Version version(ResultSet row) throws SQLException {
        return new Version(row.getString("id"), Type.valueOf(row.getString("document_type")),
                row.getString("version"), row.getString("locale"), row.getString("content_hash"),
                row.getObject("published_at", OffsetDateTime.class).toInstant(),
                row.getObject("effective_at", OffsetDateTime.class).toInstant(),
                row.getBoolean("requires_acceptance"));
    }

    private static final RowMapper<Document> DOCUMENT = (row, index) ->
            new Document(version(row), row.getString("content"));

    static Document verified(Document document) {
        String content = document.content();
        if (content.isBlank() || content.getBytes(StandardCharsets.UTF_8).length > 200_000 || content.contains("{{")
                || content.contains("\r") || content.contains("\ufeff") || content.contains("\u0000")
                || content.contains("<!--") || content.contains("Проект — не вступил в силу")
                || content.contains("Draft — not in force") || !content.endsWith("\n")
                || !hash(content).equals(document.version().contentHash())) {
            throw LegalException.unavailable();
        }
        return document;
    }

    private static String hash(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
