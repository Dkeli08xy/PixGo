package com.example.pixgobackend.net;

/** 网络层异常（统一中文提示，便于前端直接展示）。 */
public class NetException extends RuntimeException {

    public NetException(String message) {
        super(message);
    }

    public NetException(String message, Throwable cause) {
        super(message, cause);
    }
}
