package com.example.demo.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The single store configuration row (id 1); children are replaced as a whole on each save. */
@Entity
@Table(name = "store_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoreSettings {
    public static final short SINGLETON_ID = 1;

    @Id private Short id;
    @Column(name = "store_name") private String storeName;
    @Column(name = "hotline") private String hotline;
    @Column(name = "support_email") private String supportEmail;
    @Column(name = "shipping_fee") private long shippingFee = 30_000L;
    @Column(name = "version") private long version;
    @Column(name = "updated_by") private Long updatedBy;
    @Column(name = "updated_at") private Instant updatedAt;

    /** Applies a validated profile and optional shipping fee, and moves to the next version. */
    public void apply(String storeName, String hotline, String supportEmail, Long shippingFee, long actor, Instant at) {
        this.storeName = storeName;
        this.hotline = hotline;
        this.supportEmail = supportEmail;
        if (shippingFee != null) this.shippingFee = shippingFee;
        this.version = version + 1;
        this.updatedBy = actor;
        this.updatedAt = at;
    }
}
