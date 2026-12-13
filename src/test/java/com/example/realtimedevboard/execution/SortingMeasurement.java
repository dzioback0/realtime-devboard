package com.example.realtimedevboard.execution;

import org.junit.jupiter.api.Test;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rikiavimo matavimas tikrame sandbox'e (Java ir Python, insertion sort ir merge sort, 100–1600 elementų).
 * Paleidžiama tik rankomis, nes trunka kelias minutes ir reikia Docker:
 * ./mvnw -Dtest=SortingMeasurement test
 * Klasės vardas specialiai nesibaigia „Test“ arba „IT“, todėl su test ir verify ji nepasileidžia.
 * <p>
 * Kiekvienas (kalba, dydis) yra atskiras Run. Programa pati sugeneruoja masyvą (LCG su seed 42, vienodas abiem kalboms),
 * 10 kartų apšyla, 50 kartų matuoja tik rikiavimą (nanoTime / perf_counter_ns) ir patikrina, kad abu algoritmai
 * davė tą patį surikiuotą masyvą. Ribos tokios pat kaip produkcijoje, išskyrus vykdymo laiką: 60 s vietoj 10 s,
 * nes Python insertion sort su 1600 elementų 60 kartų netilptų į 10 s.
 * Rezultatai: target/measurements/sorting.csv (visi matavimai) ir sorting-summary.csv (mediana, p95, augimas).
 */
class SortingMeasurement {

    static final int[] SIZES = {100, 200, 400, 800, 1600};
    static final ExecutionProperties LIMITS = new ExecutionProperties("eclipse-temurin:21-jdk",
            Duration.ofSeconds(60), Duration.ofSeconds(15), "256m", "128m", "0.5", 128, "16m", 65536, 65536, 1);
    static final Path OUTPUT = Path.of("target", "measurements");

    static final String JAVA = """
            public class Main {
                static final int N = __N__, WARMUP = 10, RUNS = 50;
                static long state = 42; // seed

                // LCG: tas pats generatorius kaip Python programoje, todėl masyvai identiški
                static int next(int n) {
                    state = (state * 1103515245L + 12345L) % 2147483648L;
                    return (int) (state % n) + 1;
                }

                static void insertion(int[] a) {
                    for (int i = 1; i < a.length; i++) {
                        int v = a[i];
                        int j = i - 1;
                        while (j >= 0 && a[j] > v) {
                            a[j + 1] = a[j];
                            j--;
                        }
                        a[j + 1] = v;
                    }
                }

                static void merge(int[] a, int[] tmp, int lo, int hi) {
                    if (hi - lo < 2) return;
                    int mid = (lo + hi) / 2;
                    merge(a, tmp, lo, mid);
                    merge(a, tmp, mid, hi);
                    int i = lo, j = mid, k = lo;
                    while (i < mid && j < hi) tmp[k++] = a[i] <= a[j] ? a[i++] : a[j++];
                    while (i < mid) tmp[k++] = a[i++];
                    while (j < hi) tmp[k++] = a[j++];
                    System.arraycopy(tmp, lo, a, lo, hi - lo);
                }

                static boolean sorted(int[] a) {
                    for (int i = 1; i < a.length; i++) if (a[i - 1] > a[i]) return false;
                    return true;
                }

                public static void main(String[] args) {
                    int[] data = new int[N];
                    long sum = 0;
                    for (int i = 0; i < N; i++) {
                        data[i] = next(N);
                        sum += data[i];
                    }
                    System.out.println("DATA " + N + " " + sum + " " + data[0] + " " + data[N - 1]);
                    for (int r = 0; r < WARMUP + RUNS; r++) {
                        int[] a = data.clone();
                        long t0 = System.nanoTime();
                        insertion(a);
                        long ti = System.nanoTime() - t0;

                        int[] b = data.clone();
                        int[] tmp = new int[N];
                        t0 = System.nanoTime();
                        merge(b, tmp, 0, N);
                        long tm = System.nanoTime() - t0;

                        if (!sorted(a) || !java.util.Arrays.equals(a, b)) throw new IllegalStateException("not sorted");
                        if (r >= WARMUP) System.out.println("I " + ti + "\\nM " + tm);
                    }
                    System.out.println("OK");
                }
            }
            """;

    static final String PYTHON = """
            import time

            N, WARMUP, RUNS = __N__, 10, 50
            state = 42  # seed


            # LCG: tas pats generatorius kaip Java programoje, todėl masyvai identiški
            def nxt(n):
                global state
                state = (state * 1103515245 + 12345) % 2147483648
                return state % n + 1


            def insertion(a):
                for i in range(1, len(a)):
                    v = a[i]
                    j = i - 1
                    while j >= 0 and a[j] > v:
                        a[j + 1] = a[j]
                        j -= 1
                    a[j + 1] = v


            def merge(a, tmp, lo, hi):
                if hi - lo < 2:
                    return
                mid = (lo + hi) // 2
                merge(a, tmp, lo, mid)
                merge(a, tmp, mid, hi)
                i, j, k = lo, mid, lo
                while i < mid and j < hi:
                    if a[i] <= a[j]:
                        tmp[k] = a[i]
                        i += 1
                    else:
                        tmp[k] = a[j]
                        j += 1
                    k += 1
                while i < mid:
                    tmp[k] = a[i]
                    i += 1
                    k += 1
                while j < hi:
                    tmp[k] = a[j]
                    j += 1
                    k += 1
                a[lo:hi] = tmp[lo:hi]


            data = [nxt(N) for _ in range(N)]
            print("DATA", N, sum(data), data[0], data[-1])
            for r in range(WARMUP + RUNS):
                a = data[:]
                t0 = time.perf_counter_ns()
                insertion(a)
                ti = time.perf_counter_ns() - t0

                b = data[:]
                tmp = [0] * N
                t0 = time.perf_counter_ns()
                merge(b, tmp, 0, N)
                tm = time.perf_counter_ns() - t0

                if a != b or any(a[k] > a[k + 1] for k in range(N - 1)):
                    raise SystemExit("not sorted")
                if r >= WARMUP:
                    print("I", ti)
                    print("M", tm)
            print("OK")
            """;

    @Test
    void measureSorting() throws Exception {
        Files.createDirectories(OUTPUT);
        Map<String, CodeExecutor> executors = Map.of(
                "Java", new DockerJavaExecutor(LIMITS),
                "Python", new DockerPythonExecutor(LIMITS, "python:3.13-slim"));
        Map<String, String> programs = Map.of("Java", JAVA, "Python", PYTHON);
        Map<Integer, String> dataByLanguage = new HashMap<>(); // „DATA“ eilutė turi būti vienoda abiem kalboms
        List<String> summary = new ArrayList<>();

        try (BufferedWriter raw = Files.newBufferedWriter(OUTPUT.resolve("sorting.csv"))) {
            raw.write("language,algorithm,size,iteration,elapsed_ns\n");
            for (String language : List.of("Java", "Python")) {
                Map<String, Double> previousMedian = new HashMap<>();
                for (int size : SIZES) {
                    String code = programs.get(language).replace("__N__", String.valueOf(size));
                    ExecutionResult result = executors.get(language).execute(code, LIMITS.runTimeout());
                    assertThat(result.status()).as(language + " " + size + ": " + result.message() + result.stderr())
                            .isEqualTo(ExecutionStatus.SUCCESS);
                    assertThat(result.stdout()).contains("OK");

                    Map<String, List<Long>> times = Map.of("I", new ArrayList<>(), "M", new ArrayList<>());
                    for (String line : result.stdout().split("\n")) {
                        String[] parts = line.strip().split(" ");
                        if (parts[0].equals("DATA")) {
                            String previous = dataByLanguage.putIfAbsent(size, line.strip());
                            if (previous != null) assertThat(line.strip()).as("vienodi duomenys").isEqualTo(previous);
                        } else if (times.containsKey(parts[0])) {
                            times.get(parts[0]).add(Long.parseLong(parts[1]));
                        }
                    }
                    for (String algorithm : List.of("I", "M")) {
                        List<Long> list = times.get(algorithm);
                        assertThat(list).hasSize(50);
                        String name = algorithm.equals("I") ? "insertion" : "merge";
                        for (int i = 0; i < list.size(); i++) {
                            raw.write(language + "," + name + "," + size + "," + (i + 1) + "," + list.get(i) + "\n");
                        }
                        double median = median(list) / 1e6;
                        double p95 = p95(list) / 1e6;
                        Double prev = previousMedian.put(name, median);
                        String growth = prev == null ? "" : String.format(Locale.ROOT, "%.2f", median / prev);
                        summary.add(String.format(Locale.ROOT, "%s,%s,%d,%.3f,%.3f,%s,%d",
                                language, name, size, median, p95, growth, result.durationMs()));
                    }
                }
            }
        }
        Files.writeString(OUTPUT.resolve("sorting-summary.csv"),
                "language,algorithm,size,median_ms,p95_ms,growth_vs_previous_size,whole_run_ms\n"
                        + String.join("\n", summary) + "\n");
        System.out.println("kalba,algoritmas,dydis,mediana_ms,p95_ms,augimas,viso_Run_ms");
        summary.forEach(System.out::println);
        dataByLanguage.forEach((size, data) -> System.out.println(data));
    }

    /** Dviejų vidurinių reikšmių vidurkis, kai reikšmių skaičius lyginis. */
    static double median(List<Long> values) {
        List<Long> s = values.stream().sorted().toList();
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
    }

    /** Surikiuota reikšmė vietoje ceil(0,95 × N), skaičiuojant nuo 1. */
    static double p95(List<Long> values) {
        List<Long> s = values.stream().sorted().toList();
        return s.get((int) Math.ceil(0.95 * s.size()) - 1);
    }
}
