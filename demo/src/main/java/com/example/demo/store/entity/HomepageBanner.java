package com.example.demo.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "homepage_banners")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HomepageBanner {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "display_order") private int displayOrder;
    @Column(name = "image_id") private UUID imageId;
    @Column(name = "title") private String title;
    @Column(name = "subtitle") private String subtitle;
    @Column(name = "link_path") private String linkPath;
    @Column(name = "active") private boolean active;
    @Column(name = "starts_at") private Instant startsAt;
    @Column(name = "ends_at") private Instant endsAt;

    public HomepageBanner(int displayOrder, UUID imageId, String title, String subtitle, String linkPath,
            boolean active, Instant startsAt, Instant endsAt) {
        this.displayOrder = displayOrder;
        this.imageId = imageId;
        this.title = title;
        this.subtitle = subtitle;
        this.linkPath = linkPath;
        this.active = active;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
    }

    /** Active and inside {@code [startsAt, endsAt)}; open ends are unbounded. */
    public boolean isVisibleAt(Instant now) {
        return active && (startsAt == null || !now.isBefore(startsAt)) && (endsAt == null || now.isBefore(endsAt));
    }
}
