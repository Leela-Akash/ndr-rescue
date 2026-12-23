package com.ndrrescue.tms;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    @Test
    void stopsAtTheLimitAndOpensAgainAsOldCallsAgeOut() {
        RateLimiter limiter = new RateLimiter(2);

        assertThat(limiter.tryAcquire("a", 0)).isZero();
        assertThat(limiter.tryAcquire("a", SECOND)).isZero();
        assertThat(limiter.tryAcquire("a", 2 * SECOND)).isEqualTo(58 * SECOND);
        assertThat(limiter.tryAcquire("a", 60 * SECOND)).isZero();
    }

    @Test
    void eachKeyHasItsOwnBudget() {
        RateLimiter limiter = new RateLimiter(1);

        assertThat(limiter.tryAcquire("a", 0)).isZero();
        assertThat(limiter.tryAcquire("b", 0)).isZero();
    }
}
