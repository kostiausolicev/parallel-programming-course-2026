package lab3.stage1;

import lab3.Schedule;

import static lab3.stage1.DepartureIndex.flightId;
import static lab3.stage1.DepartureIndex.lowerBound;
import static lab3.stage1.SearchResult.NO_FLIGHT;

/** Выполняет поиск маршрутов по общему индексу расписания. */
public final class RouteSearch {
    private static final int MINUTES_PER_DAY = 1_440;
    private static final int MIN_CONNECTION = 60;
    private static final int MAX_CONNECTION = 360;

    private final Schedule schedule;
    private final DepartureIndex departures;

    public RouteSearch(Schedule schedule) {
        this.schedule = schedule;
        this.departures = new DepartureIndex(schedule);
    }

    record FirstFlights(int origin, int destination, long[] flights, int start, int end) {
        int size() {
            return end - start;
        }

        int flightIdAt(int index) {
            return flightId(flights[index]);
        }
    }

    FirstFlights firstFlights(SearchQuery query) {
        int origin = schedule.airportId(query.from());
        int destination = schedule.airportId(query.to());
        if (origin < 0 || destination < 0 || origin == destination) {
            return new FirstFlights(origin, destination, DepartureIndex.NO_DEPARTURES, 0, 0);
        }
        long[] flights = departures.from(origin);
        int start = lowerBound(flights, query.day() * MINUTES_PER_DAY);
        int end = lowerBound(flights, (query.day() + 1) * MINUTES_PER_DAY);
        return new FirstFlights(origin, destination, flights, start, end);
    }

    public int firstFlightCount(SearchQuery query) {
        return firstFlights(query).size();
    }

    /** Перебирает первые рейсы диапазона последовательно на текущем потоке. */
    SearchResult searchRange(FirstFlights roots, int start, int end) {
        SearchResult result = new SearchResult();
        for (int i = start; i < end; i++) {
            result.merge(searchFromFirstFlight(roots.origin(), roots.destination(), roots.flightIdAt(i)));
        }
        return result;
    }

    /** Запускает DFS для заданного первого рейса со своим счётчиком и списком лучших маршрутов. */
    SearchResult searchFromFirstFlight(int origin, int destination, int first) {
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
        // Если текущий аэропорт является точкой назначения, то выходим
        if (airport == destination) {
            result.addCount(1);
            result.consider(price, arrival - firstDeparture, first, second, NO_FLIGHT);
            return;
        }

        int earliest = arrival + MIN_CONNECTION;
        int latest = arrival + MAX_CONNECTION;
        if (second != NO_FLIGHT) {
            // Получаем список прямых рейсов между текущим аэропортом и назначением
            long[] flights = departures.between(airport, destination);
            // Определяем границы окна для поиска рейсов
            int start = lowerBound(flights, earliest);
            int end = lowerBound(flights, latest + 1);
            result.addCount(end - start);
            // Перебираем рейсы из окна
            for (int i = start; i < end; i++) {
                // По ключу получаем номер рейса
                int third = flightId(flights[i]);
                // Считаем стоимость
                long totalPrice = price + schedule.price(third);
                if (result.canFitPrice(totalPrice)) {
                    result.consider(totalPrice, schedule.arr(third) - firstDeparture, first, second, third);
                }
            }
            return;
        }

        // Ищем все варианты вылета из аэропорта назначения с ограничением временного окна
        long[] flights = departures.from(airport);
        int start = lowerBound(flights, earliest)
        int end = lowerBound(flights, latest + 1);
        for (int i = start; i < end; i++) {
            int next = flightId(flights[i]);
            int nextAirport = schedule.to(next);
            // Если следующий аэропорт это не он сам и не изначальный аэропорт, то идем дальше по дереву
            if (nextAirport != origin && nextAirport != airport) {
                dfs(origin, destination, firstDeparture, price + schedule.price(next), first, next, result);
            }
        }
    }
}
