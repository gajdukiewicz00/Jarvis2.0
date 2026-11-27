package org.jarvis.memory.hcr;

/** Public errors contain no provider responses, SQL, credentials or memory text. */
public class HcrException extends RuntimeException {
    private final int status;
    private final String code;
    public HcrException(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    public int status() { return status; }
    public String code() { return code; }
    public static HcrException unavailable(String dependency) {
        return new HcrException(503, "DEPENDENCY_UNAVAILABLE", dependency + " is unavailable");
    }
    public static HcrException invalidModelOutput() {
        return new HcrException(502, "INVALID_MODEL_OUTPUT", "Model output failed validation");
    }
    public static HcrException notFound() { return new HcrException(404, "MEMORY_NOT_FOUND", "Memory not found"); }
    public static HcrException conflict() {
        return new HcrException(409, "VERSION_CONFLICT", "Memory changed; read the current version and retry");
    }
}
