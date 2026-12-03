package io.github.iamsbbushi.pocketagent;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

public final class OpenCodeIds {
    private static final char[] BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private OpenCodeIds() {}

    public static String session() {
        return create("ses", true);
    }

    public static String request() {
        return create("msg", false);
    }

    static String create(String prefix, boolean descending) {
        long counter = COUNTER.updateAndGet(value -> value >= 0xFFE ? 1 : value + 1);
        long encoded = System.currentTimeMillis() * 0x1000L + counter;
        if (descending) encoded = ~encoded;
        String time = String.format(Locale.US, "%012x", encoded & 0xFFFFFFFFFFFFL);
        byte[] random = new byte[14];
        RANDOM.nextBytes(random);
        StringBuilder suffix = new StringBuilder(14);
        for (byte value : random) suffix.append(BASE62[(value & 0xFF) % BASE62.length]);
        return prefix + "_" + time + suffix;
    }
}
