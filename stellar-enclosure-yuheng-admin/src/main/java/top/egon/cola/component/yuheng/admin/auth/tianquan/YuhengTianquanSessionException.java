package top.egon.cola.component.yuheng.admin.auth.tianquan;

import org.springframework.http.HttpStatus;

/**
 * Exception thrown when Tianquan unified session verification fails for Yuheng admin requests.
 */
public class YuhengTianquanSessionException extends RuntimeException {

    private final HttpStatus status;

    private YuhengTianquanSessionException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static YuhengTianquanSessionException unauthorized(String message) {
        return new YuhengTianquanSessionException(HttpStatus.UNAUTHORIZED, message);
    }

    public static YuhengTianquanSessionException forbidden(String message) {
        return new YuhengTianquanSessionException(HttpStatus.FORBIDDEN, message);
    }
}
