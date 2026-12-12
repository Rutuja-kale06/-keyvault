package io.keyvault.policy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpMatcherTest {

    @Test
    void matchesExactAddresses() {
        assertTrue(IpMatcher.matches("10.12.4.18", "10.12.4.18"));
        assertFalse(IpMatcher.matches("10.12.4.19", "10.12.4.18"));
    }

    @Test
    void matchesCidrBlocks() {
        assertTrue(IpMatcher.matches("10.12.4.18", "10.0.0.0/8"));
        assertTrue(IpMatcher.matches("10.12.4.18", "10.12.4.0/24"));
        assertTrue(IpMatcher.matches("192.168.1.255", "192.168.1.255/32"));
        assertFalse(IpMatcher.matches("11.12.4.18", "10.0.0.0/8"));
        assertFalse(IpMatcher.matches("10.12.5.18", "10.12.4.0/24"));
    }

    @Test
    void matchesStarSegments() {
        assertTrue(IpMatcher.matches("10.20.31.44", "10.20.*.*"));
        assertFalse(IpMatcher.matches("10.21.31.44", "10.20.*.*"));
    }

    @Test
    void normalizesIpv4MappedAndLoopbackAddresses() {
        assertTrue(IpMatcher.matches("::ffff:10.1.2.3", "10.1.2.3"));
        assertTrue(IpMatcher.matches("0:0:0:0:0:0:0:1", "127.0.0.1"));
        assertTrue(IpMatcher.matches("::1", "127.0.0.1"));
    }

    @Test
    void treatsBlankRulesAsNoMatch() {
        assertFalse(IpMatcher.matches("10.1.2.3", ""));
        assertFalse(IpMatcher.matches("10.1.2.3", "   "));
        assertFalse(IpMatcher.matches(null, "10.1.2.3"));
    }

    @Test
    void rejectsMalformedRules() {
        assertFalse(IpMatcher.matches("10.1.2.3", "10.1.2.0/33"));
        assertFalse(IpMatcher.matches("10.1.2.3", "10.1.2.0/not-a-number"));
        assertFalse(IpMatcher.matches("10.1.2.999", "10.1.2.0/24"));
    }
}
