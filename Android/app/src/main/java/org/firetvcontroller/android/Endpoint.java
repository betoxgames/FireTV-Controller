package org.firetvcontroller.android;

import java.net.InetAddress;
import java.net.UnknownHostException;

final class Endpoint {
    final InetAddress address;
    final String host;
    final int port;

    private Endpoint(InetAddress address, int port) {
        this.address = address;
        this.host = address.getHostAddress();
        this.port = port;
    }

    static Endpoint parse(String host, String port) {
        String[] parts = host.trim().split("\\.", -1);
        String portText = port.trim();
        if (parts.length != 4 || !portText.matches("[0-9]{1,5}")) return null;
        byte[] bytes = new byte[4];
        for (int i = 0; i < bytes.length; i++) {
            if (!parts[i].matches("[0-9]{1,3}")) return null;
            int part = Integer.parseInt(parts[i]);
            if (part > 255) return null;
            bytes[i] = (byte) part;
        }
        int number = Integer.parseInt(portText);
        int first = bytes[0] & 0xff;
        if (number < 1 || number > 65535 || first == 0 || first >= 224) return null;
        try {
            return new Endpoint(InetAddress.getByAddress(bytes), number);
        } catch (UnknownHostException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
