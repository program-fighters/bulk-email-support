package com.bulkEmail.common.id;

import java.net.InetAddress;
import java.util.UUID;

public final class InstanceId {
    public static final String VALUE = host() + "-" + UUID.randomUUID().toString().substring(0, 8);

    private InstanceId() {
    }

    private static String host() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "node";
        }
    }
}
