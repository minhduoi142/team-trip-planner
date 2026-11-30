package com.tripplanner.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class FailoverAiGatewayTest {

    private static final AiRequest REQUEST = new AiRequest("test", "s", "u", "n", Map.of(), 100);

    private final TestClock clock = new TestClock(Instant.parse("2026-12-01T03:00:00Z"));

    /** Nhà cung cấp giả: mỗi lượt gọi lấy hành vi kế tiếp trong danh sách. */
    private static final class FakeProvider implements AiGateway {
        final String label;
        final List<Supplier<AiResult>> behaviours = new ArrayList<>();
        int calls;

        FakeProvider(String label) {
            this.label = label;
        }

        FakeProvider then(Supplier<AiResult> behaviour) {
            behaviours.add(behaviour);
            return this;
        }

        @Override
        public AiResult generateJson(AiRequest request) {
            Supplier<AiResult> b = behaviours.get(Math.min(calls, behaviours.size() - 1));
            calls++;
            return b.get();
        }
    }

    private static Supplier<AiResult> ok(String label) {
        return () -> new AiResult("{}", label, AiUsage.NONE);
    }

    private FailoverAiGateway failover(FakeProvider... providers) {
        return new FailoverAiGateway(List.of(providers), java.util.Arrays.stream(providers).map(p -> p.label).toList(),
                1, clock);
    }

    @Test
    void usesFirstProviderWhenItWorks() {
        FakeProvider groq = new FakeProvider("Groq").then(ok("Groq"));
        FakeProvider cf = new FakeProvider("CF").then(ok("CF"));
        assertThat(failover(groq, cf).generateJson(REQUEST).providerLabel()).isEqualTo("Groq");
        assertThat(cf.calls).isZero();
    }

    @Test
    void retryableErrorFallsBackToNextProvider() {
        FakeProvider groq = new FakeProvider("Groq").then(() -> {
            throw new AiUnavailableException("5xx", true);
        });
        FakeProvider cf = new FakeProvider("CF").then(ok("CF"));
        assertThat(failover(groq, cf).generateJson(REQUEST).providerLabel()).isEqualTo("CF");
    }

    @Test
    void configErrorAndBlockedDoNotFallBack() {
        FakeProvider groq = new FakeProvider("Groq")
                .then(() -> {
                    throw new AiUnavailableException("401", false);
                });
        FakeProvider cf = new FakeProvider("CF").then(ok("CF"));
        FailoverAiGateway gateway = failover(groq, cf);
        assertThatThrownBy(() -> gateway.generateJson(REQUEST)).isInstanceOf(AiUnavailableException.class);
        assertThat(cf.calls).isZero();

        FakeProvider blocked = new FakeProvider("Groq").then(() -> {
            throw new AiBlockedException("chặn");
        });
        FakeProvider cf2 = new FakeProvider("CF").then(ok("CF"));
        assertThatThrownBy(() -> failover(blocked, cf2).generateJson(REQUEST)).isInstanceOf(AiBlockedException.class);
        assertThat(cf2.calls).isZero();
    }

    @Test
    void rateLimitedProviderRestsUntilRetryAfter() {
        FakeProvider groq = new FakeProvider("Groq")
                .then(() -> {
                    throw AiUnavailableException.rateLimited("429", 60L);
                })
                .then(ok("Groq"));
        FakeProvider cf = new FakeProvider("CF").then(ok("CF"));
        FailoverAiGateway gateway = failover(groq, cf);

        assertThat(gateway.generateJson(REQUEST).providerLabel()).isEqualTo("CF");
        assertThat(gateway.generateJson(REQUEST).providerLabel()).isEqualTo("CF");   // Groq đang nghỉ
        assertThat(groq.calls).isEqualTo(1);
        clock.advance(Duration.ofSeconds(61));
        assertThat(gateway.generateJson(REQUEST).providerLabel()).isEqualTo("Groq");
    }

    @Test
    void singleProviderRateLimitedSurfacesError() {
        FakeProvider groq = new FakeProvider("Groq").then(() -> {
            throw AiUnavailableException.rateLimited("429", 60L);
        });
        FailoverAiGateway gateway = failover(groq);
        assertThatThrownBy(() -> gateway.generateJson(REQUEST)).isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isRetryable()).isTrue());
        assertThat(groq.calls).isEqualTo(1);   // lượt 2 không gọi lại khi đang nghỉ
    }

    @Test
    void busyWhenConcurrencyLimitReached() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeProvider slow = new FakeProvider("Groq").then(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new AiResult("{}", "Groq", AiUsage.NONE);
        });
        FailoverAiGateway gateway = failover(slow);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<AiResult> first = pool.submit(() -> gateway.generateJson(REQUEST));
            entered.await();
            assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                    .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isBusy()).isTrue());
            release.countDown();
            assertThat(first.get().providerLabel()).isEqualTo("Groq");
        }
    }
}
