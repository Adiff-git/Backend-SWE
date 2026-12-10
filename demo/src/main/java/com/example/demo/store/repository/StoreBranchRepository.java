package com.example.demo.store.repository;

import com.example.demo.store.entity.StoreBranch;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreBranchRepository extends JpaRepository<StoreBranch, Long> {
    List<StoreBranch> findAllByOrderByDisplayOrderAsc();
}
