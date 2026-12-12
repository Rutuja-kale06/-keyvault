package io.keyvault.policy;

import java.util.regex.Pattern;

/**
 * Minimal IP allowlist matcher supporting exact addresses, CIDR blocks, and star segments
 * (e.g. {@code 10.20.*.*}). IPv6 addresses must match exactly.
 */
public final class IpMatcher {

    private IpMatcher() {
    }

    public static boolean matches(String clientIp, String rule) {
        if (clientIp == null || rule == null || rule.isBlank()) {
            return false;
        }
        String ip = normalize(clientIp);
        String candidate = rule.trim();
        if (candidate.contains("/")) {
            return matchesCidr(ip, candidate);
        }
        if (candidate.contains("*")) {
            String regex = candidate.replace(".", "\\.").replace("*", "[0-9]{1,3}");
            return Pattern.matches(regex, ip);
        }
        return ip.equalsIgnoreCase(candidate);
    }

    public static String normalize(String ip) {
        if (ip == null) {
            return "";
        }
        String value = ip.trim();
        if (value.startsWith("::ffff:")) {
            value = value.substring(7);
        }
        return value.equals("0:0:0:0:0:0:0:1") || value.equals("::1") ? "127.0.0.1" : value;
    }

    private static boolean matchesCidr(String ip, String cidr) {
        String[] parts = cidr.split("/");
        if (parts.length != 2) {
            return false;
        }
        byte[] address = parseIpv4(ip);
        byte[] network = parseIpv4(parts[0]);
        if (address == null || network == null) {
            return false;
        }
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ex) {
            return false;
        }
        if (prefix < 0 || prefix > 32) {
            return false;
        }
        int fullBytes = prefix / 8;
        int remainingBits = prefix % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (address[i] != network[i]) {
                return false;
            }
        }
        if (remainingBits == 0) {
            return true;
        }
        int mask = 0xFF << (8 - remainingBits);
        return (address[fullBytes] & mask) == (network[fullBytes] & mask);
    }

    private static byte[] parseIpv4(String value) {
        String[] octets = value.split("\\.");
        if (octets.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            try {
                int octet = Integer.parseInt(octets[i]);
                if (octet < 0 || octet > 255) {
                    return null;
                }
                bytes[i] = (byte) octet;
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return bytes;
    }
}
