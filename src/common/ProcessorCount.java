package common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public record ProcessorCount(int threads, boolean physical) {
    public static ProcessorCount detect() throws InterruptedException {
        int available = Runtime.getRuntime().availableProcessors();
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        try {
            int cores = 0;
            if (os.contains("linux")) {
                cores = linuxPhysicalCores();
            } else if (os.startsWith("mac")) {
                cores = readCount("/usr/sbin/sysctl", "-n", "hw.physicalcpu");
            } else if (os.startsWith("windows")) {
                cores = readCount("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                        "(Get-CimInstance Win32_Processor | Measure-Object -Property NumberOfCores -Sum).Sum");
            }
            if (cores > 0) {
                return new ProcessorCount(Math.min(cores, available), true);
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            // Use the JVM's count when the OS cannot provide its topology.
        }
        return new ProcessorCount(available, false);
    }

    private static int linuxPhysicalCores() throws IOException {
        String prefix = "Cpus_allowed_list:";
        String allowedCpus = Files.readAllLines(Path.of("/proc/self/status")).stream()
                .filter(line -> line.startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new IOException("Process CPU list unavailable"))
                .substring(prefix.length()).trim();

        Set<String> cores = new HashSet<>();
        Path cpuDirectory = Path.of("/sys/devices/system/cpu");
        for (String cpuRange : allowedCpus.split(",")) {
            String[] bounds = cpuRange.trim().split("-", 2);
            int first = Integer.parseInt(bounds[0]);
            int last = bounds.length == 1 ? first : Integer.parseInt(bounds[1]);
            for (int cpu = first; cpu <= last; cpu++) {
                Path topology = cpuDirectory.resolve("cpu" + cpu).resolve("topology/core_cpus_list");
                // Logical CPUs backed by the same physical core have the same list.
                cores.add(Files.readString(topology).trim());
            }
        }
        return cores.size();
    }

    private static int readCount(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Physical core count unavailable");
            }
            String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return Integer.parseInt(result.trim());
        } finally {
            process.destroyForcibly();
        }
    }
}
