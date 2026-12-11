// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

/** State shared by the UI, tiles and both backends. Never infer state from display text. */
enum BackendState {
    UNKNOWN("状态未知"), READING("读取中"), WORKING("切换中"),
    OFF("已关闭"), ON("已开启"), SCENE("场景已开启"), PENDING("等待蓝牙切换"),
    CLEANUP("待恢复"), EXTERNAL("其他入口已开启"), BUSY("蓝牙忙"),
    NO_ROUTE("无蓝牙媒体输出"), BLOCKED("暂不可切换"), INCOMPATIBLE("接口不兼容"),
    DIRECT_OFFLINE("LSPosed 未应答"), SCENE_OFFLINE("Shizuku 未连接"),
    AUTH("等待授权"), FAILED("操作未确认");

    final String title;
    BackendState(String title) { this.title = title; }

    static final class Snapshot {
        final BackendState state;
        final String detail;
        final int action;
        Snapshot(BackendState state, String detail) { this(state, detail, -1); }
        Snapshot(BackendState state, String detail, int action) {
            this.state = state; this.detail = detail; this.action = action;
        }
        boolean active() { return state == ON || state == SCENE; }
        boolean working() { return state == READING || state == WORKING; }
        boolean needsSetup() { return state == AUTH || state == SCENE_OFFLINE || state == DIRECT_OFFLINE; }
    }
}
