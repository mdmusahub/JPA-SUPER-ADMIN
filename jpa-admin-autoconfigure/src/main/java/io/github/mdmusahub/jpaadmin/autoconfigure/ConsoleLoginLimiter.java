package io.github.mdmusahub.jpaadmin.autoconfigure;

import io.github.mdmusahub.jpaadmin.web.ErrorViews.SignInNotice;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

/**
 * One limiter per console chain, reached only on a CSRF-checked form login. Neither the manager nor its state
 * is a bean. The two tables hold digests of submitted names and servlet addresses, never credentials or requests.
 */
final class ConsoleLoginLimiter implements AuthenticationManager {

    private static final int KEYS_PER_TABLE = 5_000;
    private static final long WINDOW = Duration.ofMinutes(10).toNanos();
    private static final long LOCK = Duration.ofMinutes(15).toNanos();
    private static final long SWEEP_INTERVAL = Duration.ofMinutes(1).toNanos();
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private final AuthenticationManager delegate;
    private final LongSupplier clock;
    private final Mac mac = newMac();
    private final Table names = new Table(5);
    private final Table addresses = new Table(20);
    private long lastSweep;

    ConsoleLoginLimiter(AuthenticationManager delegate, LongSupplier clock) {
        this.delegate = delegate;
        this.clock = clock;
        this.lastSweep = clock.getAsLong();
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        // The form filter has already trimmed the name. Preserve case and use the original attempt, even for
        // an unknown name which the provider will replace with the stand-in user.
        Keys keys = reserve(authentication.getName(), address(authentication.getDetails()));
        if (keys == null) {
            throw new BadCredentialsException("Bad credentials");
        }

        Authentication result;
        try {
            // BCrypt runs outside the monitor. Only a completed credential check changes failure history.
            result = delegate.authenticate(authentication);
        } catch (BadCredentialsException failure) {
            SignInNotice notice = finish(keys, Outcome.FAILURE);
            if (notice != null) {
                throw new SignInFailure(notice);
            }
            throw failure;
        } catch (RuntimeException | Error fault) {
            finish(keys, Outcome.FAULT);
            throw fault;
        }
        finish(keys, result != null && result.isAuthenticated() ? Outcome.SUCCESS : Outcome.FAULT);
        return result;
    }

    static final class SignInFailure extends BadCredentialsException {
        final SignInNotice notice;

        SignInFailure(SignInNotice notice) {
            super("Bad credentials");
            this.notice = notice;
        }
    }

    private enum Outcome { SUCCESS, FAILURE, FAULT }

    private record Keys(String name, String address) {
    }

    /** Reserve both slots or neither, including when competing requests are still checking credentials. */
    private synchronized Keys reserve(String name, String address) {
        long now = clock.getAsLong();
        Keys keys = new Keys(digest(name), digest(address));
        if (now - lastSweep >= SWEEP_INTERVAL || names.fullFor(keys.name()) || addresses.fullFor(keys.address())) {
            names.sweep(now);
            addresses.sweep(now);
            lastSweep = now;
        }
        boolean nameAvailable = names.available(keys.name(), now);
        boolean addressAvailable = addresses.available(keys.address(), now);
        if (!nameAvailable || !addressAvailable) {
            if (names.locked(keys.name()) || addresses.locked(keys.address())) {
                throw new SignInFailure(SignInNotice.LOCKED);
            }
            return null;
        }
        names.reserve(keys.name());
        addresses.reserve(keys.address());
        return keys;
    }

    private synchronized SignInNotice finish(Keys keys, Outcome outcome) {
        long now = clock.getAsLong();
        int nameFailures = names.finish(keys.name(), now, outcome);
        int addressFailures = addresses.finish(keys.address(), now, outcome);
        if (nameFailures == names.limit || addressFailures == addresses.limit) {
            return SignInNotice.LOCKED;
        }
        return nameFailures == names.limit - 1 ? SignInNotice.WARNING : null;
    }

    private static Mac newMac() {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(KeyGenerator.getInstance("HmacSHA256").generateKey());
            return mac;
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot initialise console sign-in rate limiting", failure);
        }
    }

    // Mac is mutable. Only reserve uses it, under the same monitor as the tables.
    private String digest(String value) {
        return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    /** Trust only the servlet's remote address. All missing or invalid values share the empty key. */
    private static String address(Object details) {
        if (!(details instanceof WebAuthenticationDetails web) || web.getRemoteAddress() == null) {
            return "";
        }
        String value = web.getRemoteAddress();
        if (IPV4.matcher(value).matches()) {
            String[] parts = value.split("\\.");
            for (int i = 0; i < parts.length; i++) {
                int octet = Integer.parseInt(parts[i]);
                if (octet > 255) {
                    return "";
                }
                parts[i] = Integer.toString(octet);
            }
            return String.join(".", parts);
        }
        // Only colon-containing IPv6 literals reach the JDK parser. No host names, zones or DNS lookups.
        if (value.indexOf(':') >= 0 && IPV6.matcher(value).matches()) {
            try {
                return InetAddress.getByName(value).getHostAddress();
            } catch (UnknownHostException invalid) {
                return "";
            }
        }
        return "";
    }

    private static final class Table {
        private final int limit;
        private final Map<String, Counter> entries = new HashMap<>();

        Table(int limit) {
            this.limit = limit;
        }

        boolean fullFor(String key) {
            return entries.size() >= KEYS_PER_TABLE && !entries.containsKey(key);
        }

        boolean available(String key, long now) {
            Counter counter = entries.get(key);
            if (counter == null) {
                return entries.size() < KEYS_PER_TABLE;
            }
            counter.expire(now, limit);
            if (counter.idle()) {
                entries.remove(key);
            }
            return counter.failures.size() + counter.pending < limit;
        }

        void reserve(String key) {
            entries.computeIfAbsent(key, ignored -> new Counter()).pending++;
        }

        boolean locked(String key) {
            Counter counter = entries.get(key);
            return counter != null && counter.failures.size() == limit;
        }

        int finish(String key, long now, Outcome outcome) {
            Counter counter = entries.get(key);
            counter.pending--;
            counter.expire(now, limit);
            if (outcome == Outcome.SUCCESS) {
                counter.failures.clear();
            } else if (outcome == Outcome.FAILURE) {
                counter.failures.addLast(now);
            }
            if (counter.idle()) {
                entries.remove(key);
            }
            return counter.failures.size();
        }

        void sweep(long now) {
            entries.values().removeIf(counter -> {
                counter.expire(now, limit);
                return counter.idle();
            });
        }
    }

    private static final class Counter {
        private final ArrayDeque<Long> failures = new ArrayDeque<>();
        private int pending;

        boolean idle() {
            return pending == 0 && failures.isEmpty();
        }

        void expire(long now, int limit) {
            // A full deque is locked until 15 minutes after the last failure. No request can add to it
            // or move that deadline, and no checks remain pending when the final slot becomes a failure.
            if (failures.size() == limit) {
                if (now - failures.getLast() >= LOCK) {
                    failures.clear();
                }
                return;
            }
            while (!failures.isEmpty() && now - failures.getFirst() >= WINDOW) {
                failures.removeFirst();
            }
        }
    }
}
