package lab3.stage1;

import lab3.Schedule;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class Stage1 {
    private Stage1() {}

    /** Загружает расписание, создаёт общий пул и выполняет запросы по одному. */
    public static void main(String[] args) throws Exception {
        Path data = Path.of("data");
        int threads = Runtime.getRuntime().availableProcessors();
        int threshold = SearchRunner.DEFAULT_THRESHOLD;
        SearchRunner.Mode mode = SearchRunner.Mode.FIXED;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--data" -> data = Path.of(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                case "--mode" -> mode = SearchRunner.Mode.valueOf(args[++i].toUpperCase(Locale.ROOT));
                case "--threshold" -> threshold = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }

        RouteSearch search = new RouteSearch(Schedule.open(data.resolve("schedule.bin")));
        List<SearchQuery> queries = SearchQuery.read(data.resolve("queries.txt"));
        try (SearchRunner runner = new SearchRunner(search, mode, threads, threshold)) {
            for (SearchQuery query : queries) {
                long started = System.nanoTime();
                SearchResult result = runner.search(query, null);
                long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

                System.out.printf("Q%d %s %s %d count=%d ms=%d%n",
                        query.number(), query.from(), query.to(), query.day(), result.count(), millis);
                for (SearchResult.Route route : result.topRoutes()) {
                    System.out.printf("  %d %d %s%n", route.price(), route.duration(), route.flightIds());
                }
            }
        }
    }
}
