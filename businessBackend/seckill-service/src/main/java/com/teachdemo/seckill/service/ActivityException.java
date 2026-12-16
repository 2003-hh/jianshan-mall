package com.teachdemo.seckill.service;

public class ActivityException extends RuntimeException {
    public final int status;
    public final String code;

    public ActivityException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static ActivityException invalid(String message) {
        return new ActivityException(400, "INVALID_INPUT", message);
    }

    static ActivityException conflict() {
        return new ActivityException(409, "STATE_CONFLICT", "当前活动状态不支持此操作");
    }
}
