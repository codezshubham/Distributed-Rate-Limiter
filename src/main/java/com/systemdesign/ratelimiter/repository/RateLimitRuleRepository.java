package com.systemdesign.ratelimiter.repository;

import com.systemdesign.ratelimiter.model.RateLimitRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RateLimitRuleRepository extends JpaRepository<RateLimitRule, Long> {

    List<RateLimitRule> findByActiveTrueOrderByCreatedAtAsc();
}
