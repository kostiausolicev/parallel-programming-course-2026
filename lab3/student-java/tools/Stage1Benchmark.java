package lab3;

import lab3.stage1.RouteSearch;
import lab3.stage1.SearchQuery;
import lab3.stage1.SearchResult;
import lab3.stage1.SearchRunner;
import lab3.stage1.SearchRunner.Mode;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentSkipListMap;

public final class Stage1Benchmark {
    private static final List<Integer> QUERY_NUMBERS = List.of(1, 2, 6, 11);
    private static final int HEAVY_QUERY = 6;
    private static final int WARMUP_ROUNDS = 3;
    private static final int SAMPLE_ROUNDS = 7;
    private static final long SHUFFLE_SEED = 2026;

    private record Config(String scenario, Mode mode, int threads, int threshold) {}

    private record Sample(Config config, int query, int round, long nanos, long routes, int firstFlights) {}

    private final RouteSearch search;
    private final List<SearchQuery> queries;
    private final Map<Integer, SearchResult> expected = new HashMap<>();

    private Stage1Benchmark(Path data) throws IOException {
        search = new RouteSearch(Schedule.open(data.resolve("schedule.bin")));
        queries = SearchQuery.read(data.resolve("queries.txt")).stream()
                .filter(query -> QUERY_NUMBERS.contains(query.number()))
                .toList();
        if (queries.size() != QUERY_NUMBERS.size()) {
            throw new IllegalArgumentException("queries.txt must contain Q1, Q2, Q6 and Q11");
        }
    }

    private void checkAnswer(SearchQuery query, SearchResult result) {
        SearchResult reference = expected.putIfAbsent(query.number(), result);
        if (reference != null && !reference.sameAnswer(result)) {
            throw new IllegalStateException("Different results for Q" + query.number());
        }
    }

    /** Прогрев и замеры используют один пул для данной конфигурации. */
    private List<Sample> measure(Config config, List<SearchQuery> selected) throws Exception {
        List<Sample> samples = new ArrayList<>();
        try (SearchRunner runner = new SearchRunner(search, config.mode(), config.threads(), Math.max(1, config.threshold()))) {
            for (int round = 0; round < WARMUP_ROUNDS + SAMPLE_ROUNDS; round++) {
                for (int i = 0; i < selected.size(); i++) {
                    SearchQuery query = selected.get((i + round) % selected.size());
                    long start = System.nanoTime();
                    SearchResult result = runner.search(query, null);
                    long nanos = System.nanoTime() - start;
                    checkAnswer(query, result);
                    if (round >= WARMUP_ROUNDS) {
                        samples.add(new Sample(config, query.number(), round - WARMUP_ROUNDS + 1,
                                nanos, result.count(), search.firstFlightCount(query)));
                    }
                }
            }
        }
        System.err.printf("%s %s threads=%d threshold=%d%n",
                config.scenario(), config.mode().label(), config.threads(), config.threshold());
        return samples;
    }

    private static List<Config> scalingConfigs(int processors) {
        List<Integer> threadCounts = new ArrayList<>();
        for (int threads = 1; threads < processors; threads *= 2) {
            threadCounts.add(threads);
        }
        threadCounts.add(processors);
        threadCounts.add(2 * processors);
        List<Config> configs = new ArrayList<>();
        configs.add(new Config("scaling", Mode.SEQUENTIAL, 1, 0));
        for (int threads : threadCounts) {
            configs.add(new Config("scaling", Mode.FIXED, threads, 1));
            configs.add(new Config("scaling", Mode.FORKJOIN, threads, SearchRunner.DEFAULT_THRESHOLD));
        }
        Collections.shuffle(configs, new Random(SHUFFLE_SEED));
        return configs;
    }

    private static List<Config> thresholdConfigs(int processors, int firstFlights) {
        List<Config> configs = new ArrayList<>();
        int lastThreshold = Math.max(16, (firstFlights + 3) / 4);
        for (int threshold = 1; threshold < lastThreshold; threshold *= 2) {
            configs.add(new Config("threshold", Mode.FORKJOIN, processors, threshold));
        }
        configs.add(new Config("threshold", Mode.FORKJOIN, processors, lastThreshold));
        Collections.shuffle(configs, new Random(SHUFFLE_SEED));
        return configs;
    }

    private static long median(List<Long> times) {
        return times.stream().sorted().skip(times.size() / 2).findFirst().orElseThrow();
    }

    private static Config fastest(List<Sample> samples, int processors) {
        Map<Config, List<Long>> perConfig = new HashMap<>();
        for (Sample sample : samples) {
            Config config = sample.config();
            if (sample.query() == HEAVY_QUERY && config.threads() == processors && config.mode() != Mode.SEQUENTIAL) {
                perConfig.computeIfAbsent(config, ignored -> new ArrayList<>()).add(sample.nanos());
            }
        }
        return perConfig.entrySet().stream().min(Comparator.comparingLong(entry -> median(entry.getValue())))
                .orElseThrow().getKey();
    }

    /** Отдельный прогон со счётчиками маршрутов, чтобы сбор статистики не влиял на замер времени. */
    private void profile(PrintWriter output, SearchQuery query, String role, Config config) throws Exception {
        Map<String, Long> counts = new ConcurrentSkipListMap<>();
        try (SearchRunner runner = new SearchRunner(search, config.mode(), config.threads(), config.threshold())) {
            runner.search(query, null);
            SearchResult result = runner.search(query,
                    routes -> counts.merge(Thread.currentThread().getName(), routes, Long::sum));
            checkAnswer(query, result);
            if (counts.values().stream().mapToLong(Long::longValue).sum() != result.count()) {
                throw new IllegalStateException("Worker counts do not match Q" + query.number());
            }
        }
        for (int i = counts.size() + 1; i <= config.threads(); i++) {
            counts.put("idle-" + i, 0L);
        }
        for (Map.Entry<String, Long> worker : counts.entrySet()) {
            output.printf("Q%d,%s,%s,%d,%d,%s,%d%n", query.number(), role, config.mode().label(),
                    config.threads(), config.threshold(), worker.getKey(), worker.getValue());
        }
    }

    private static void writeSamples(Path output, List<Sample> samples) throws IOException {
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(output))) {
            writer.println("scenario,query,mode,threads,threshold,round,nanos,routes,first_flights");
            for (Sample sample : samples) {
                Config config = sample.config();
                writer.printf("%s,Q%d,%s,%d,%d,%d,%d,%d,%d%n", config.scenario(), sample.query(),
                        config.mode().label(), config.threads(), config.threshold(), sample.round(), sample.nanos(),
                        sample.routes(), sample.firstFlights());
            }
            if (writer.checkError()) {
                throw new IOException("Could not write " + output);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: lab3.Stage1Benchmark <data-dir> <output-dir>");
        }
        Path output = Path.of(args[1]);
        Files.createDirectories(output);
        Stage1Benchmark benchmark = new Stage1Benchmark(Path.of(args[0]));
        int processors = Runtime.getRuntime().availableProcessors();
        SearchQuery heavy = benchmark.queries.stream().filter(query -> query.number() == HEAVY_QUERY)
                .findFirst().orElseThrow();
        List<Sample> samples = new ArrayList<>();
        for (Config config : scalingConfigs(processors)) {
            samples.addAll(benchmark.measure(config, benchmark.queries));
        }
        for (Config config : thresholdConfigs(processors, benchmark.search.firstFlightCount(heavy))) {
            samples.addAll(benchmark.measure(config, List.of(heavy)));
        }
        writeSamples(output.resolve("samples.csv"), samples);
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(output.resolve("workers.csv")))) {
            writer.println("query,role,mode,threads,threshold,worker,routes");
            benchmark.profile(writer, heavy, "simplest", new Config("scaling", Mode.FIXED, processors, 1));
            benchmark.profile(writer, heavy, "fastest", fastest(samples, processors));
            if (writer.checkError()) {
                throw new IOException("Could not write worker data");
            }
        }
        Files.writeString(output.resolve("environment.txt"), """
                processors=%d
                os=%s %s %s
                java=%s %s
                warmup_rounds=%d
                sample_rounds=%d
                shuffle_seed=%d
                """.formatted(processors, System.getProperty("os.name"), System.getProperty("os.version"),
                System.getProperty("os.arch"), System.getProperty("java.vendor"), System.getProperty("java.runtime.version"),
                WARMUP_ROUNDS, SAMPLE_ROUNDS, SHUFFLE_SEED));
    }
}
