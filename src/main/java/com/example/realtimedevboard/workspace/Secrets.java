package com.example.realtimedevboard.workspace;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/** Atsitiktiniai kvietimo kodai ir prisijungimo užklausų žetonai. Abu turi būti neatspėjami, todėl SecureRandom, niekada Random. */
final class Secrets {

    /** Be 0/o, 1/l/i: lengva perskaityti balsu ir įvesti. 31^8 (apie 8,5e11) kodų. */
    private static final String CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private Secrets() {
    }

    /** pvz. k7f2-x9qa */
    static String inviteCode() {
        StringBuilder code = new StringBuilder(9);
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                code.append('-');
            }
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    /** Ką žmonės įklijuoja: tarpai aplink, didžiosios raidės. */
    static String normalizeCode(String code) {
        return code == null ? "" : code.strip().toLowerCase(Locale.ROOT);
    }

    /** 256 atsitiktiniai bitai, kuriais svečias įrodo, kad prisijungimo užklausa jo. Saugoma tik jų maiša. */
    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Palyginimas pastoviu laiku, kad patikros trukmė neišduotų, kiek simbolių sutapo. */
    static boolean sameHash(String expectedHash, String token) {
        return token != null && MessageDigest.isEqual(expectedHash.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                sha256(token).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
