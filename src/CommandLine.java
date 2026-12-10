final class CommandLine {
    private CommandLine() {}

    static int parsePort(String value, int minimum) {
        int port;
        try {
            port = Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("TCP port must be an integer", failure);
        }
        if (port < minimum || port > 65_535) {
            throw new IllegalArgumentException("TCP port must be between " + minimum + " and 65535");
        }
        return port;
    }

    static Throwable rootCause(Throwable failure) {
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        return failure;
    }

    static String detail(Throwable failure) {
        String message = failure.getClass().getSimpleName();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && !cause.getMessage().isBlank()) {
                message = cause.getMessage();
            }
        }
        return message;
    }
}
