package networking.tests;

/**
 * Minimal manual test harness: no JUnit dependency, since the project has no build tool
 * wired up yet. assertTrue() just prints PASS/FAIL per check; main() runs every test class
 * and exits non-zero if anything failed, so this can be used as a basic CI gate too.
 */
public final class TestRunner {

    private static int passed;
    private static int failed;

    public static void assertTrue(String description, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  [PASS] " + description);
        } else {
            failed++;
            System.out.println("  [FAIL] " + description);
        }
    }

    public static void main(String[] args) throws Exception {
        runSuite("FrameCodecTest (NET-03)", FrameCodecTest::run);
        runSuite("TcpServerLoopbackTest (NET-01)", TcpServerLoopbackTest::run);
        runSuite("TcpClientTest (NET-02)", TcpClientTest::run);
        runSuite("MultipleClientsTest (NET-04)", MultipleClientsTest::run);
        runSuite("AsyncCommunicationTest (NET-05)", AsyncCommunicationTest::run);
        runSuite("ConnectionLifecycleTest (NET-06)", ConnectionLifecycleTest::run);

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private interface Suite {
        void run() throws Exception;
    }

    private static void runSuite(String name, Suite suite) {
        System.out.println(name + ":");
        try {
            suite.run();
        } catch (Exception e) {
            failed++;
            System.out.println("  [FAIL] " + name + " threw " + e);
            e.printStackTrace();
        }
    }
}
