package com.testforge.backend.tools;

import com.testforge.backend.config.AllowlistProperties;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Hosts that DOM inspection may reach (B-050, FR-022, SC-008). Loopback hosts are always allowed. Hosts from
 * {@code testforge.allowlist.hosts} are added. Matching is case-insensitive and exact (no wildcards). The
 * check runs before any request is sent, and again for every browser request (see {@link DomInspector}).
 */
public class AllowlistGuard {

    /** Where an allowed host came from. */
    public enum AllowedBy { LOOPBACK, CONFIGURED }

    /** The result of a check. {@code allowedBy} is null when the host is refused. */
    public record Decision(boolean allowed, String host, AllowedBy allowedBy) {
    }

    private static final Pattern BARE_HOST = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*");

    private final Map<String, AllowedBy> hosts = new LinkedHashMap<>();

    public AllowlistGuard(AllowlistProperties properties) {
        hosts.put("localhost", AllowedBy.LOOPBACK);
        hosts.put("127.0.0.1", AllowedBy.LOOPBACK);
        for (String configured : properties.hosts()) {
            String host = configured == null ? "" : configured.trim().toLowerCase(Locale.ROOT);
            if (!BARE_HOST.matcher(host).matches()) {
                throw new IllegalArgumentException(
                        "testforge.allowlist.hosts entries must be bare host names, without scheme, port, or path");
            }
            hosts.putIfAbsent(host, AllowedBy.CONFIGURED);
        }
    }

    public Decision check(String host) {
        String normalized = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        AllowedBy allowedBy = normalized.isEmpty() ? null : hosts.get(normalized);
        return new Decision(allowedBy != null, normalized, allowedBy);
    }

    /** The allowed host names, in order: loopback first, then configured. Returned on HOST_NOT_ALLOWED. */
    public List<String> allowedHostNames() {
        return List.copyOf(hosts.keySet());
    }

    /** The lower-case host of an absolute URL, or null when the URL has no host. */
    public static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            String host = new URI(url.trim()).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }
}
