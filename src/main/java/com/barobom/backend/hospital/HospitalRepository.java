package com.barobom.backend.hospital;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 승인된 병원의 기본 저장과 식별자 조회를 제공한다. */
public interface HospitalRepository extends JpaRepository<Hospital, UUID> { }
