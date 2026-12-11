// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import java.util.regex.Pattern;

final class Protocol {
    static final String APP = "org.twsaudio.latency";
    static final String BLUETOOTH = "com.android.bluetooth";
    static final String ACTION = APP + ".DIRECT_V1";
    static final String DEFAULT_PACKAGE = "com.tencent.tmgp.dfm";
    static final String BUILD = "PD2171_A_15.3.19.0.W10";
    static final String SIGNATURE_PERMISSION = APP + ".permission.DIRECT";
    static final String DIRECT_IDLE = "direct_idle";
    static final String TOKEN = "verb";
    static final int STATUS = 0, ON = 1, OFF = 2, REPLY = 8231;
    static final String MODE = "is_game_mode", GAME = "current_game_package";
    static final String TARGET = "iQOO TWS 2";
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    static boolean validPackage(String name) {
        return name != null && name.length() <= 200 && PACKAGE.matcher(name).matches();
    }
    static boolean approvedBuild(String model, String display, int sdk) {
        return sdk == 35 && "V2171A".equals(model) && BUILD.equals(display);
    }
    private Protocol() {}
}
