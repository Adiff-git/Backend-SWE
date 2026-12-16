package com.example.demo.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Immutable audit record of one saved configuration version. */
@Entity
@Table(name = "store_settings_revisions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoreSettingsRevision {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "version") private long version;
    @Column(name = "actor_user_id") private long actorUserId;
    @Column(name = "changed_at") private Instant changedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "snapshot") private String snapshot;

    public StoreSettingsRevision(long version, long actorUserId, Instant changedAt, String snapshot) {
        this.version = version;
        this.actorUserId = actorUserId;
        this.changedAt = changedAt;
        this.snapshot = snapshot;
    }
}
