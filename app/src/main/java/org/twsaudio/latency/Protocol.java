// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import java.util.regex.Pattern;

final class Protocol {
    static final String APP = "org.twsaudio.latency";
    static final String BLUETOOTH = "com.android.bluetooth";
    static final String ACTION = APP + ".DIRECT_V2";
    static final String DEFAULT_PACKAGE = "com.tencent.tmgp.dfm";
    static final String SIGNATURE_PERMISSION = APP + ".permission.DIRECT";
    static final String DIRECT_IDLE = "direct_idle", DIRECT_ATTEMPTED = "direct_attempted";
    static final String TOKEN = "verb", RESULT_STATE = "state", RESULT_ACTION = "action";
    static final int STATUS = 0, ON = 1, OFF = 2, REPLY = 8231;
    static final int DIRECT_MIN_API = 34;
    static final String MODE = "is_game_mode", GAME = "current_game_package";
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    static boolean validPackage(String name) {
        return name != null && name.length() <= 200 && PACKAGE.matcher(name).matches();
    }
    static boolean blank(String value) { return value == null || value.isEmpty(); }
    static boolean inactiveMode(String value) { return blank(value) || "0".equals(value); }
    static boolean flagEnabled(String value) {
        return "true".equals(value) || "1".equals(value) || "on".equals(value) || "yes".equals(value) || "y".equals(value);
    }
    private Protocol() {}
}
