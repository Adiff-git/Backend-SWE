package com.example.demo.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "store_branches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoreBranch {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "display_order") private int displayOrder;
    @Column(name = "name") private String name;
    @Column(name = "address") private String address;
    @Column(name = "phone") private String phone;
    @Column(name = "opening_hours") private String openingHours;
    @Column(name = "active") private boolean active;

    public StoreBranch(int displayOrder, String name, String address, String phone, String openingHours,
            boolean active) {
        this.displayOrder = displayOrder;
        this.name = name;
        this.address = address;
        this.phone = phone;
        this.openingHours = openingHours;
        this.active = active;
    }
}
