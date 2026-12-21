package com.neurobyte.ratelimiter.util;

import java.net.InetAddress;
import java.net.UnknownHostException;

public final class CidrRange {
    private final byte[] network;
    private final int prefixLength;

    private CidrRange(byte[] network, int prefixLength) {
        this.network = network;
        this.prefixLength = prefixLength;
    }

    public static CidrRange parse(String cidr) {
        String[] parts = cidr.trim().split("/", -1);
        if (parts.length > 2 || parts[0].isBlank() || !parts[0].matches("[0-9a-fA-F:.]+")) {
            throw new IllegalArgumentException("Invalid trusted proxy CIDR configuration");
        }
        try {
            byte[] address = InetAddress.getByName(parts[0]).getAddress();
            int bits = address.length * 8;
            int prefix = parts.length == 1 ? bits : Integer.parseInt(parts[1]);
            if (prefix < 0 || prefix > bits) throw new IllegalArgumentException();
            byte[] network = address.clone();
            for (int i = 0; i < network.length; i++) {
                int remaining = prefix - i * 8;
                int mask = remaining >= 8 ? 255 : remaining <= 0 ? 0 : (255 << (8 - remaining)) & 255;
                network[i] &= (byte) mask;
            }
            return new CidrRange(network, prefix);
        } catch (UnknownHostException | NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid trusted proxy CIDR configuration", ex);
        }
    }

    public boolean contains(String address) {
        try {
            byte[] candidate = InetAddress.getByName(address).getAddress();
            if (candidate.length != network.length) return false;
            for (int i = 0; i < network.length; i++) {
                int remaining = prefixLength - i * 8;
                int mask = remaining >= 8 ? 255 : remaining <= 0 ? 0 : (255 << (8 - remaining)) & 255;
                if ((candidate[i] & mask) != (network[i] & mask)) return false;
            }
            return true;
        } catch (UnknownHostException ex) {
            return false;
        }
    }
}
