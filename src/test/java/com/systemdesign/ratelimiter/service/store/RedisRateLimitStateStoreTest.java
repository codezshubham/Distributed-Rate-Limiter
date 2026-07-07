package com.systemdesign.ratelimiter.service.store;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RedisRateLimitStateStoreTest {

    @Test
    void scriptArgsAreSerializedAsStringsForStringRedisTemplate() {
        List<String> args = RedisRateLimitStateStore.toScriptArgs(3, 0.05, 1720000000000L, 1, 60L);

        assertEquals(List.of("3", "0.05", "1720000000000", "1", "60"), args);
    }
}
