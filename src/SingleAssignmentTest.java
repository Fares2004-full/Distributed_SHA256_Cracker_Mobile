import com.cracker.engine.Sha256Hasher;
import common.Assignment;
import common.AssignmentResult;
import common.ComputationStatus;

import java.nio.charset.StandardCharsets;

public class SingleAssignmentTest {
    public static void main(String[] args) throws Exception {
        String hash = new Sha256Hasher().hash("bb".getBytes(StandardCharsets.US_ASCII));

        AssignmentResult found = Main.runAssignment(new Assignment(7, 2, 4, hash, "ab", 2));
        checkResult(found, 2, 7, ComputationStatus.FOUND);
        if (found.matchIndex() != 3 || !"bb".equals(found.match())) {
            throw new AssertionError("Expected the match at index 3, got " + found);
        }

        AssignmentResult miss = Main.runAssignment(new Assignment(8, 0, 2, hash, "ab", 2));
        checkResult(miss, 0, 8, ComputationStatus.NOT_FOUND);
        if (miss.hashesComputed() != 2) {
            throw new AssertionError("Expected the worker to check both candidates, got " + miss);
        }

        AssignmentResult failed = Main.runAssignment(new Assignment(9, 0, 5, hash, "ab", 2));
        checkResult(failed, 0, 9, ComputationStatus.FAILED);

        System.out.println("Single worker TCP checks passed for FOUND, NOT_FOUND, and FAILED.");
    }

    private static void checkResult(AssignmentResult result, long chunkId, long attemptId, ComputationStatus status) {
        if (result.chunkId() != chunkId || result.attemptId() != attemptId || result.status() != status) {
            throw new AssertionError("Unexpected result: " + result);
        }
    }
}
