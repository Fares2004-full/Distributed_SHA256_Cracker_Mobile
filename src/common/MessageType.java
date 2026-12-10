package common;

public enum MessageType {
    REGISTER(1),
    REGISTERED(2),
    HEARTBEAT(3),
    ASSIGN(4),
    RESULT(5),
    ABORT(6),
    SHUTDOWN(7);

    private final int code;

    MessageType(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static MessageType fromCode(int code) {
        for (MessageType type : MessageType.values()) {
            if (type.code == code) {
                return type;
            }
        }
        throw new IllegalArgumentException("Invalid MessageType code: " + code);
    }

}
