package com.simeon.home;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Works out the web address in whatever someone typed. Forgiving on purpose: a wrong guess falls back to a search. */
final class WebAddress {
    private WebAddress() {}

    // "https://", and the ways it goes wrong on a phone: "HTTPS//", "http:/", "https ; //".
    private static final Pattern WEB = Pattern.compile("(?is)^(https?)\\s*(?:[:;]\\s*/*|//+)\\s*(\\S.*)$");
    private static final Pattern OTHER = Pattern.compile("(?is)^[a-z][a-z0-9+.-]*://.*$");
    private static final Pattern HOST = Pattern.compile("^(\\[[0-9A-Fa-f:.]+\\]|[^\\s:@\\[\\]]+)(:\\d{1,5})?$");
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern HOME_NETWORK = Pattern.compile("^(localhost|127\\..*|10\\..*|192\\.168\\..*|172\\.(1[6-9]|2\\d|3[01])\\..*|[^.]+|.*\\.(local|lan|home|localhost))$");

    /** The address to open, or null when it reads like a search. */
    static String from(String typed) {
        String t = typed.replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").replace('\u00A0', ' ').trim()
            .replaceAll("^[<\"'\u201C\u2018]+|[>\"'\u201D\u2019]+$", "").trim();
        Matcher web = WEB.matcher(t);
        if (web.matches()) {
            String rest = tidy(web.group(2));
            if (host(rest) != null) return web.group(1).toLowerCase() + "://" + rest;
            return OTHER.matcher(t).matches() ? t : null;
        }
        if (OTHER.matcher(t).matches()) return t;
        if (t.regionMatches(true, 0, "www", 0, 3)) t = tidy(t);
        Matcher h = host(t);
        if (h == null) return null;
        String name = h.group(1).toLowerCase(), port = h.group(2);
        boolean ip = IPV4.matcher(name).matches() || name.startsWith("[");
        if (!ip && !name.equals("localhost") && port == null) {
            String end = name.replaceAll("\\.+$", "").replaceAll("^.*\\.", "");
            // "Se7en", "2.0" and "wait..." are not places.
            if (!name.contains(".") || name.startsWith(".") || name.contains("..") || end.length() < 2 || end.matches("\\d+")) return null;
        }
        return (HOME_NETWORK.matcher(name).matches() ? "http://" : "https://") + spaces(t);
    }

    /** The part before the first / ? or #, when it could be a computer's name. */
    private static Matcher host(String s) {
        Matcher m = HOST.matcher(s.split("[/?#]", 2)[0]);
        return m.matches() ? m : null;
    }

    /** Phones put a space after a full stop: "www. example. com/page". */
    private static String tidy(String s) {
        String host = s.split("[/?#]", 2)[0];
        return host.replaceAll("\\s*\\.\\s*", ".").trim() + spaces(s.substring(host.length()));
    }

    private static String spaces(String s) { return s.replaceAll("\\s", "%20"); }
}
