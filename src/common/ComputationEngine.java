package common;

public interface ComputationEngine {
     ComputationResult compute(String hash, String charSet, int length,long start, long end);
}
