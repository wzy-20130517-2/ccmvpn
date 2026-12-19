package com.ccm.vpn.next;

public enum Mode {
    GLOBAL("全局模式"),
    APPS("分应用代理"),
    PORT("仅端口");

    public final String title;
    Mode(String title) { this.title = title; }
}
