package common;

public enum ComputationStatus {
    FOUND(1),
    NOT_FOUND(2),
    CANCELED(3),
    FAILED(4);

    private final int code;

    ComputationStatus(int code) {
        this.code = code;
    }

    int code() {
        return code;
    }

    static ComputationStatus fromCode(int code) {
        for (ComputationStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown result status: " + code);
    }
}
