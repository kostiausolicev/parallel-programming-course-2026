package lab3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.RecursiveTask;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

public final class Stage1 {
    static final int DEFAULT_THRESHOLD = 8;
    private static final int MINUTES_PER_DAY = 1_440;
    private static final int MIN_CONNECTION = 60;
    private static final int MAX_CONNECTION = 360;
    private static final int NO_FLIGHT = -1;
    private static final int TOP_LIMIT = 10;

    private final Schedule schedule;
    private final DepartureIndex departures;

    Stage1(Schedule schedule) {
        this.schedule = schedule;
        this.departures = new DepartureIndex(schedule);
    }

    enum Mode {
        SEQUENTIAL, FIXED, FORKJOIN;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    record Query(int number, String from, String to, int day) {}

    private record FirstFlights(int origin, int destination, long[] flights, int start, int end) {}

    static List<Query> readQueries(Path file) throws IOException {
        List<Query> queries = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            if (!line.isBlank()) {
                String[] fields = line.strip().split("\\s+");
                queries.add(new Query(queries.size() + 1, fields[0], fields[1], Integer.parseInt(fields[2])));
            }
        }
        return queries;
    }

    private FirstFlights firstFlights(Query query) {
        int origin = schedule.airportId(query.from());
        int destination = schedule.airportId(query.to());
        if (origin < 0 || destination < 0 || origin == destination) {
            return new FirstFlights(origin, destination, DepartureIndex.NO_DEPARTURES, 0, 0);
        }
        long[] flights = departures.byAirport[origin];
        int start = lowerBound(flights, query.day() * MINUTES_PER_DAY);
        int end = lowerBound(flights, (query.day() + 1) * MINUTES_PER_DAY);
        return new FirstFlights(origin, destination, flights, start, end);
    }

    int firstFlightCount(Query query) {
        FirstFlights roots = firstFlights(query);
        return roots.end() - roots.start();
    }

    /** Отправляет в пул по одной задаче на первый рейс нужного дня и объединяет результаты. */
    private SearchResult searchFixed(FirstFlights roots, ExecutorService executor, LongConsumer recordWork)
            throws InterruptedException, ExecutionException {
        List<Future<SearchResult>> tasks = new ArrayList<>(roots.end() - roots.start());
        for (int i = roots.start(); i < roots.end(); i++) {
            int first = (int) roots.flights()[i];
            tasks.add(executor.submit(() -> {
                SearchResult partial = searchFromFirstFlight(roots.origin(), roots.destination(), first);
                if (recordWork != null) {
                    recordWork.accept(partial.count());
                }
                return partial;
            }));
        }
        SearchResult result = new SearchResult();
        for (Future<SearchResult> task : tasks) {
            result.merge(task.get());
        }
        return result;
    }

    /** Перебирает первые рейсы диапазона последовательно на текущем потоке. */
    private SearchResult searchRange(FirstFlights roots, int start, int end) {
        SearchResult result = new SearchResult();
        for (int i = start; i < end; i++) {
            int first = (int) roots.flights()[i];
            result.merge(searchFromFirstFlight(roots.origin(), roots.destination(), first));
        }
        return result;
    }

    private final class SearchTask extends RecursiveTask<SearchResult> {
        private final FirstFlights roots;
        private final int start;
        private final int end;
        private final int threshold;
        private final LongConsumer recordWork;

        private SearchTask(FirstFlights roots, int start, int end, int threshold, LongConsumer recordWork) {
            this.roots = roots;
            this.start = start;
            this.end = end;
            this.threshold = threshold;
            this.recordWork = recordWork;
        }

        @Override
        protected SearchResult compute() {
            if (end - start <= threshold) {
                SearchResult result = searchRange(roots, start, end);
                if (recordWork != null) {
                    recordWork.accept(result.count());
                }
                return result;
            }
            int middle = start + (end - start) / 2;
            SearchTask left = new SearchTask(roots, start, middle, threshold, recordWork);
            left.fork();
            SearchResult result = new SearchTask(roots, middle, end, threshold, recordWork).compute();
            result.merge(left.join());
            return result;
        }
    }

    /** Держит один пул на все запросы или выполняет их в вызывающем потоке. */
    final class Runner implements AutoCloseable {
        private final Mode mode;
        private final int threshold;
        private final ExecutorService executor;

        Runner(Mode mode, int threads, int threshold) {
            if (threads < 1 || threshold < 1) {
                throw new IllegalArgumentException("--threads and --threshold must be positive");
            }
            this.mode = mode;
            this.threshold = threshold;
            this.executor = switch (mode) {
                case SEQUENTIAL -> null;
                case FIXED -> Executors.newFixedThreadPool(threads);
                case FORKJOIN -> new ForkJoinPool(threads);
            };
        }

        SearchResult search(Query query, LongConsumer recordWork) throws InterruptedException, ExecutionException {
            FirstFlights roots = firstFlights(query);
            return switch (mode) {
                case SEQUENTIAL -> searchRange(roots, roots.start(), roots.end());
                case FIXED -> searchFixed(roots, executor, recordWork);
                case FORKJOIN -> ((ForkJoinPool) executor).invoke(
                        new SearchTask(roots, roots.start(), roots.end(), threshold, recordWork));
            };
        }

        @Override
        public void close() {
            if (executor != null) {
                executor.close();
            }
        }
    }

    /** Запускает DFS для заданного первого рейса со своим счётчиком и списком лучших маршрутов. */
    private SearchResult searchFromFirstFlight(int origin, int destination, int first) {
        SearchResult result = new SearchResult();
        if (schedule.to(first) != origin) {
            dfs(origin, destination, schedule.dep(first), schedule.price(first), first, NO_FLIGHT, result);
        }
        return result;
    }

    /** Продолжает маршрут в пределах двух пересадок и завершает поиск ветки при достижении цели. */
    private void dfs(int origin, int destination, int firstDeparture, long price,
                     int first, int second, SearchResult result) {
        int last = second == NO_FLIGHT ? first : second;
        int airport = schedule.to(last);
        int arrival = schedule.arr(last);
        if (airport == destination) {
            result.count++;
            result.consider(price, arrival - firstDeparture, first, second, NO_FLIGHT);
            return;
        }

        int earliest = arrival + MIN_CONNECTION;
        int latest = arrival + MAX_CONNECTION;
        if (second != NO_FLIGHT) {
            // После двух рейсов остаётся только прямой перелёт до цели. Все рейсы в окне можно посчитать сразу.
            long[] flights = departures.bySegment[airport][destination];
            int start = lowerBound(flights, earliest);
            int end = lowerBound(flights, latest + 1);
            result.count += end - start;
            for (int i = start; i < end; i++) {
                int third = (int) flights[i];
                long totalPrice = price + schedule.price(third);
                if (result.canFitPrice(totalPrice)) {
                    result.consider(totalPrice, schedule.arr(third) - firstDeparture, first, second, third);
                }
            }
            return;
        }

        long[] flights = departures.byAirport[airport];
        int end = lowerBound(flights, latest + 1);
        for (int i = lowerBound(flights, earliest); i < end; i++) {
            int next = (int) flights[i];
            int nextAirport = schedule.to(next);
            if (nextAirport != origin && nextAirport != airport) {
                dfs(origin, destination, firstDeparture, price + schedule.price(next), first, next, result);
            }
        }
    }

    // В старших битах хранится время вылета, в младших — ID рейса.
    private static long departureKey(int minute, int flightId) {
        return ((long) minute << Integer.SIZE) | flightId;
    }

    /** Находит позицию первого рейса с вылетом в указанную минуту или позже. */
    private static int lowerBound(long[] flights, int minute) {
        int position = Arrays.binarySearch(flights, departureKey(minute, 0));
        return position >= 0 ? position : -position - 1;
    }

    private static final class DepartureIndex {
        private static final long[] NO_DEPARTURES = new long[0];

        private final long[][] byAirport;
        private final long[][][] bySegment;

        /** Строит отсортированные по вылету списки для каждого аэропорта и каждой пары аэропортов. */
        private DepartureIndex(Schedule schedule) {
            int nAirports = schedule.nAirports;
            int[] airportCounts = new int[nAirports];
            int[][] segmentCounts = new int[nAirports][nAirports];
            for (int flight = 0; flight < schedule.nFlights; flight++) {
                int origin = schedule.from(flight);
                airportCounts[origin]++;
                segmentCounts[origin][schedule.to(flight)]++;
            }

            byAirport = new long[nAirports][];
            bySegment = new long[nAirports][nAirports][];
            for (int origin = 0; origin < nAirports; origin++) {
                byAirport[origin] = new long[airportCounts[origin]];
                for (int destination = 0; destination < nAirports; destination++) {
                    int count = segmentCounts[origin][destination];
                    bySegment[origin][destination] = count == 0 ? NO_DEPARTURES : new long[count];
                }
            }
            for (int flight = 0; flight < schedule.nFlights; flight++) {
                int origin = schedule.from(flight);
                int destination = schedule.to(flight);
                long key = departureKey(schedule.dep(flight), flight);
                byAirport[origin][--airportCounts[origin]] = key;
                bySegment[origin][destination][--segmentCounts[origin][destination]] = key;
            }
            for (int origin = 0; origin < nAirports; origin++) {
                Arrays.sort(byAirport[origin]);
                for (long[] flights : bySegment[origin]) {
                    Arrays.sort(flights);
                }
            }
        }
    }

    private record Route(long price, int duration, int first, int second, int third) {
        /** Форматирует ID рейсов маршрута через дефис в порядке перелётов. */
        private String flightIds() {
            if (second == NO_FLIGHT) {
                return Integer.toString(first);
            }
            if (third == NO_FLIGHT) {
                return first + "-" + second;
            }
            return first + "-" + second + "-" + third;
        }
    }

    static final class SearchResult {
        private long count;
        private final List<Route> top = new ArrayList<>(TOP_LIMIT);

        long count() {
            return count;
        }

        boolean sameAnswer(SearchResult other) {
            return count == other.count && top.equals(other.top);
        }

        private boolean canFitPrice(long price) {
            return top.size() < TOP_LIMIT || price <= top.getLast().price();
        }

        /** Вставляет маршрут на его место в рейтинге, если он входит в десятку лучших. */
        private void consider(long price, int duration, int first, int second, int third) {
            int position = top.size();
            while (position > 0 && comesBefore(price, duration, first, second, third, top.get(position - 1))) {
                position--;
            }
            if (position == TOP_LIMIT) {
                return;
            }
            if (top.size() == TOP_LIMIT) {
                top.removeLast();
            }
            top.add(position, new Route(price, duration, first, second, third));
        }

        /** Сравнивает маршруты по цене, времени в пути и затем по ID рейсов по порядку. */
        private static boolean comesBefore(long price, int duration, int first, int second, int third, Route other) {
            if (price != other.price()) {
                return price < other.price();
            }
            if (duration != other.duration()) {
                return duration < other.duration();
            }
            if (first != other.first()) {
                return first < other.first();
            }
            if (second != other.second()) {
                return second < other.second();
            }
            return third < other.third();
        }

        /** Прибавляет число маршрутов из другой задачи и учитывает её лучшие маршруты в общем рейтинге. */
        private void merge(SearchResult other) {
            count += other.count;
            for (Route route : other.top) {
                consider(route.price(), route.duration(), route.first(), route.second(), route.third());
            }
        }
    }

    /** Загружает расписание, создаёт общий пул и выполняет запросы по одному. */
    public static void main(String[] args) throws Exception {
        Path data = Path.of("data");
        int threads = Runtime.getRuntime().availableProcessors();
        int threshold = DEFAULT_THRESHOLD;
        Mode mode = Mode.FIXED;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--data" -> data = Path.of(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                case "--mode" -> mode = Mode.valueOf(args[++i].toUpperCase(Locale.ROOT));
                case "--threshold" -> threshold = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }

        Stage1 stage = new Stage1(Schedule.open(data.resolve("schedule.bin")));
        List<Query> queries = readQueries(data.resolve("queries.txt"));
        try (Runner runner = stage.new Runner(mode, threads, threshold)) {
            for (Query query : queries) {
                long started = System.nanoTime();
                SearchResult result = runner.search(query, null);
                long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

                System.out.printf("Q%d %s %s %d count=%d ms=%d%n",
                        query.number(), query.from(), query.to(), query.day(), result.count(), millis);
                for (Route route : result.top) {
                    System.out.printf("  %d %d %s%n", route.price(), route.duration(), route.flightIds());
                }
            }
        }
    }
}
