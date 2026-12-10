package worker.registration;

public record RegistrationResult(boolean accepted, String reason) {

    public static RegistrationResult acknowledged() {
        return new RegistrationResult(true, null);
    }

    public static RegistrationResult rejected(String reason) {
        return new RegistrationResult(false, reason);
    }
}