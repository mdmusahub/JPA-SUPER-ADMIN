package io.github.mdmusahub.jpaadmin.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

/** All time is simulated. Count actual provider calls to distinguish a checked failure from a refusal. */
class ConsoleLoginLimiterTest {

    private static final String NAME = "Operator";
    private static final String IP = "192.0.2.10";
    private static final String OTHER = "192.0.2.11";
    private static final long WINDOW = Duration.ofMinutes(10).toNanos();
    private static final long LOCK = Duration.ofMinutes(15).toNanos();

    private final AtomicLong now = new AtomicLong();
    private final AtomicInteger calls = new AtomicInteger();
    private final ConsoleLoginLimiter limiter = new ConsoleLoginLimiter(this::check, now::get);

    private Authentication check(Authentication attempt) {
        calls.incrementAndGet();
        if (!Boolean.TRUE.equals(attempt.getCredentials())) {
            throw new BadCredentialsException("Rejected");
        }
        return UsernamePasswordAuthenticationToken.authenticated(attempt.getName(), null, List.of());
    }

    private static Authentication attempt(String name, String ip, boolean valid) {
        var token = UsernamePasswordAuthenticationToken.unauthenticated(name, valid);
        if (ip != null) {
            token.setDetails(new WebAuthenticationDetails(ip, null));
        }
        return token;
    }

    private void fail(String name, String ip) {
        int before = calls.get();
        assertThatThrownBy(() -> limiter.authenticate(attempt(name, ip, false)))
                .isInstanceOf(BadCredentialsException.class);
        assertThat(calls.get()).isEqualTo(before + 1);
    }

    private void blocked(String name, String ip) {
        int before = calls.get();
        assertThatThrownBy(() -> limiter.authenticate(attempt(name, ip, true)))
                .isInstanceOf(BadCredentialsException.class);
        assertThat(calls.get()).isEqualTo(before);
    }

    private void succeeds(String name, String ip) {
        assertThat(limiter.authenticate(attempt(name, ip, true)).isAuthenticated()).isTrue();
    }

    @Test
    void fourFailuresAcrossAddressesAllowAValidFifthAndFiveRefuseEvenAFreshAddress() {
        for (int i = 0; i < 4; i++) {
            fail(NAME, "192.0.2." + i);
        }
        succeeds(NAME, OTHER);
        for (int i = 0; i < 5; i++) {
            fail(NAME, "192.0.2." + i);
        }
        blocked(NAME, OTHER);
        succeeds("operator", OTHER);
        succeeds(NAME + "x", IP);
        blocked(NAME, IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "unrecognised"})
    void blankAndUnknownNamesEachHaveTheirOwnHistory(String name) {
        for (int i = 0; i < 5; i++) {
            fail(name, IP);
        }
        blocked(name, OTHER);
        succeeds("another", OTHER);
    }

    @Test
    void twentyFailuresAcrossNamesBlockOnlyThatAddressAndRefusalsDoNotChargeTheName() {
        for (int i = 0; i < 19; i++) {
            fail("name" + i, IP);
        }
        fail("twentieth", IP);
        for (int i = 0; i < 6; i++) {
            blocked(NAME, IP);
        }
        succeeds(NAME, OTHER);
        now.set(LOCK - 1);
        blocked("new", IP);
        now.incrementAndGet();
        succeeds("new", IP);
    }

    @Test
    void aRefusedNameDoesNotChargeTheAddressOrExtendTheLock() {
        for (int i = 0; i < 5; i++) {
            fail(NAME, IP);
        }
        now.set(LOCK - 1);
        for (int i = 0; i < 21; i++) {
            blocked(NAME, OTHER);
        }
        succeeds("another", OTHER);
        now.incrementAndGet();
        succeeds(NAME, IP);
    }

    @Test
    void aFailureDropsOutExactlyAtTenMinutesAndYoungerFailuresStillCount() {
        fail(NAME, IP);
        now.set(WINDOW - 1);
        for (int i = 0; i < 3; i++) {
            fail(NAME, IP);
        }
        now.set(WINDOW);
        fail(NAME, IP);
        fail(NAME, IP);
        blocked(NAME, IP);
    }

    @Test
    void windowIsRollingAndTheLockStartsWhenTheFifthCheckFinishes() {
        for (int i = 0; i < 4; i++) {
            fail(NAME, IP);
        }
        now.set(WINDOW - 1);
        fail(NAME, IP);
        now.addAndGet(LOCK - 1);
        blocked(NAME, IP);
        now.incrementAndGet();
        succeeds(NAME, IP);
    }

    @Test
    void successClearsBothHistoriesButPreservesOtherNamesAndAddresses() {
        for (int i = 0; i < 4; i++) {
            fail(NAME, OTHER);
            fail("other", IP);
        }
        for (int i = 0; i < 15; i++) {
            fail("a" + i, IP);
            fail("b" + i, OTHER);
        }
        succeeds(NAME, IP);
        fail(NAME, IP);
        succeeds(NAME, IP);
        fail("other", OTHER);
        blocked("other", IP);
        blocked(NAME, OTHER);
    }

    @Test
    void forwardingHeadersNeverOverrideTheAddressSuppliedByTheServlet() {
        for (int i = 0; i < 20; i++) {
            var request = new MockHttpServletRequest();
            request.setRemoteAddr(IP);
            request.addHeader("Forwarded", "for=192.0.2." + i);
            request.addHeader("X-Forwarded-For", "192.0.2." + i);
            request.addHeader("X-Real-IP", "192.0.2." + i);
            var token = UsernamePasswordAuthenticationToken.unauthenticated("attempt" + i, false);
            token.setDetails(new WebAuthenticationDetails(request));
            assertThatThrownBy(() -> limiter.authenticate(token)).isInstanceOf(BadCredentialsException.class);
        }
        assertThat(calls.get()).isEqualTo(20);
        blocked(NAME, IP);
        succeeds(NAME, OTHER);
    }

    @Test
    void numericAddressSpellingsShareCounters() {
        for (int i = 0; i < 20; i++) {
            fail("v6-" + i, i % 2 == 0 ? "2001:DB8::1" : "2001:db8:0:0:0:0:0:1");
            fail("v4-" + i, i % 2 == 0 ? "192.000.002.010" : IP);
        }
        blocked(NAME, "2001:db8::1");
        blocked(NAME, "::ffff:192.0.2.10");
        succeeds(NAME, "2001:db8::2");
    }

    @Test
    void missingInvalidAndNonNumericAddressesShareOneFallback() {
        String[] invalid = {null, "", "localhost", "1.2.3.999", "::::", "192.0.2.10:123"};
        for (int i = 0; i < 20; i++) {
            fail("bad-" + i, invalid[i % invalid.length]);
        }
        blocked(NAME, null);
        blocked(NAME, "not-an-address");
        succeeds(NAME, IP);
    }

    @Test
    void aFreshInstanceHasNoLocks() {
        for (int i = 0; i < 5; i++) {
            fail(NAME, IP);
        }
        var other = new ConsoleLoginLimiter(this::check, now::get);
        assertThat(other.authenticate(attempt(NAME, IP, true)).isAuthenticated()).isTrue();
        blocked(NAME, IP);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aFullTablePreservesExistingKeysAndReclaimsExpiredOnesBeforeRefusing(boolean fillNames) {
        for (int i = 0; i < 5; i++) {
            fail(NAME, IP);
        }
        for (int i = 1; i < 5_000; i++) {
            fail("n" + (fillNames ? i : i / 2), "2001:db8::" + Integer.toHexString(fillNames ? i / 2 : i));
        }
        blocked("new", OTHER);
        blocked(NAME, IP);
        fail("n1", "2001:db8::1");
        // Force a sweep just before expiry. The next admission must reclaim space even within the same minute.
        now.set(WINDOW - 1);
        blocked("new", OTHER);
        now.incrementAndGet();
        succeeds("new", OTHER);
        blocked(NAME, IP);
    }

    @Test
    void faultsAlwaysReleaseTheirReservationsAndDoNotCountAsFailures() {
        var provider = new ConsoleLoginLimiter(attempt -> {
            calls.incrementAndGet();
            throw new AuthenticationServiceException("Unavailable");
        }, now::get);
        for (int i = 0; i < 25; i++) {
            assertThatThrownBy(() -> provider.authenticate(attempt(NAME, IP, false)))
                    .isInstanceOf(AuthenticationServiceException.class);
        }
        assertThat(calls.get()).isEqualTo(25);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theLastSlotIsReservedWhileTheProviderRunsAndUnrelatedChecksCanProceed(boolean byName) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Authentication last = attempt(NAME, IP, false);
        var manager = new ConsoleLoginLimiter(input -> {
            if (input == last) {
                started.countDown();
                await(release);
            }
            return check(input);
        }, now::get);
        int limit = byName ? 5 : 20;
        for (int i = 1; i < limit; i++) {
            Authentication failure = attempt(byName ? NAME : "name" + i, IP, false);
            assertThatThrownBy(() -> manager.authenticate(failure)).isInstanceOf(BadCredentialsException.class);
        }

        var pool = Executors.newSingleThreadExecutor();
        try {
            var pending = pool.submit(() -> assertThatThrownBy(() -> manager.authenticate(last))
                    .isInstanceOf(BadCredentialsException.class));
            await(started);
            Authentication competing = attempt(byName ? NAME : "other", byName ? OTHER : IP, true);
            assertThatThrownBy(() -> manager.authenticate(competing)).isInstanceOf(BadCredentialsException.class);
            assertThat(manager.authenticate(attempt("unrelated", OTHER, true)).isAuthenticated()).isTrue();
            assertThat(calls.get()).isEqualTo(limit);
            release.countDown();
            pending.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> manager.authenticate(competing)).isInstanceOf(BadCredentialsException.class);
            assertThat(calls.get()).isEqualTo(limit + 1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void successKeepsPendingReservationsAndALateFailureCountsFromCompletion() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Authentication late = attempt(NAME, OTHER, false);
        var manager = new ConsoleLoginLimiter(input -> {
            if (input == late) {
                started.countDown();
                await(release);
            }
            return check(input);
        }, now::get);
        var pool = Executors.newSingleThreadExecutor();
        try {
            var pending = pool.submit(() -> assertThatThrownBy(() -> manager.authenticate(late))
                    .isInstanceOf(BadCredentialsException.class));
            await(started);
            manager.authenticate(attempt(NAME, IP, true));
            now.set(WINDOW);
            for (int i = 0; i < 4; i++) {
                assertThatThrownBy(() -> manager.authenticate(attempt(NAME, IP, false)))
                        .isInstanceOf(BadCredentialsException.class);
            }
            assertThatThrownBy(() -> manager.authenticate(attempt(NAME, IP, true)))
                    .isInstanceOf(BadCredentialsException.class);
            assertThat(calls.get()).isEqualTo(5);
            release.countDown();
            pending.get(10, TimeUnit.SECONDS);
            now.addAndGet(LOCK - 1);
            assertThatThrownBy(() -> manager.authenticate(attempt(NAME, IP, true)))
                    .isInstanceOf(BadCredentialsException.class);
            now.incrementAndGet();
            assertThat(manager.authenticate(attempt(NAME, IP, true)).isAuthenticated()).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
