package app.nexus.common.web;

import java.net.InetAddress;
import java.net.UnknownHostException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Client address helpers. Uses the TCP peer address only: forwarding headers are ignored because NEXUS is not
 * deployed behind a proxy, and trusting them would let any LAN client claim to be localhost.
 */
public final class ClientAddress {

    private ClientAddress() {
    }

    public static String of(HttpServletRequest request) {
        return request.getRemoteAddr();
    }

    public static boolean isLoopback(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        // Only parse IP literals; never trigger a DNS lookup.
        if (!ip.matches("[0-9a-fA-F:.%]+")) {
            return false;
        }
        try {
            return InetAddress.getByName(ip).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    public static boolean isLoopback(HttpServletRequest request) {
        return isLoopback(of(request));
    }
}
