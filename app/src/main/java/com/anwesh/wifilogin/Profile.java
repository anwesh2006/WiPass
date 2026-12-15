package com.anwesh.wifilogin;

import java.net.URI;

record Profile(Match match, String pattern, URI portal, String username, String password) {
    enum Match {
        EXACT("Exact name"), PREFIX("Starts with"), SUFFIX("Ends with"), INFIX("Contains");
        final String label;
        Match(String label) { this.label = label; }
    }

    Profile {
        if (pattern.trim().isEmpty() || username.trim().isEmpty() || password.isEmpty()) {
            throw new IllegalArgumentException("Enter a Wi‑Fi name pattern, username, and password.");
        }
        if (!"https".equalsIgnoreCase(portal.getScheme()) || portal.getHost() == null
                || portal.getUserInfo() != null || portal.getFragment() != null) {
            throw new IllegalArgumentException("Enter a trusted HTTPS portal page URL.");
        }
    }

    boolean matches(String ssid) {
        return switch (match) {
            case EXACT -> ssid.equals(pattern);
            case PREFIX -> ssid.startsWith(pattern);
            case SUFFIX -> ssid.endsWith(pattern);
            case INFIX -> ssid.contains(pattern);
        };
    }

    String label() {
        return match.label + " · " + pattern;
    }

    static Profile select(Iterable<Profile> profiles, String ssid) {
        Profile best = null;
        for (Profile profile : profiles) {
            if (!profile.matches(ssid)) continue;
            if (profile.match == Match.EXACT) return profile;
            if (best == null || profile.pattern.length() > best.pattern.length()) best = profile;
        }
        return best;
    }
}
