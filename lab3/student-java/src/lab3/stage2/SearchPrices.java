package lab3.stage2;

import lab3.Answer;
import lab3.Flight;
import lab3.PriceKey;
import lab3.PriceResult;
import lab3.Search;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Хранит состояние одного поиска. Несколько задач могут одновременно записывать ответы по разным ключам. */
final class SearchPrices {
    private final Search search;
    private final long requestDeadline;
    private final List<PriceKey> keys;
    private final Map<PriceKey, PriceResult> responses = new ConcurrentHashMap<>();

    SearchPrices(Search search, long reserveNanos) {
        this.search = search;
        // Сетевое ожидание заканчивается раньше общего дедлайна, чтобы успеть отправить CANCEL и собрать ответ.
        this.requestDeadline = search.deadlineNanos() - reserveNanos;
        var unique = new LinkedHashSet<PriceKey>();
        for (Search.Route route : search.routes()) {
            for (Flight flight : route.flights()) {
                unique.add(flight.priceKey());
            }
        }
        // Один ключ описывает все рейсы авиакомпании на этом направлении в этот день.
        this.keys = List.copyOf(unique);
    }

    List<PriceKey> keys() {
        return keys;
    }

    long searchId() {
        return search.id();
    }

    long remainingNanos() {
        return requestDeadline - System.nanoTime();
    }

    void record(PriceKey key, PriceResult response) {
        responses.put(key, response);
    }

    Answer answer() {
        var routes = new ArrayList<Answer.RouteResult>(search.routes().size());
        for (Search.Route route : search.routes()) {
            routes.add(priceRoute(route));
        }
        return Answer.of(search, routes);
    }

    /** Пропущенная цена оставляет маршрут частичным. Подтверждённое отсутствие мест сразу делает его недоступным. */
    private Answer.RouteResult priceRoute(Search.Route route) {
        int total = 0;
        boolean hasMissingPrice = false;
        for (Flight flight : route.flights()) {
            PriceResult response = responses.get(flight.priceKey());
            if (response == null) {
                hasMissingPrice = true;
                continue;
            }
            int price = response.priceOf(flight.id());
            if (price == -1) {
                return Answer.RouteResult.NO_SEATS;
            }
            total += price;
        }
        return hasMissingPrice ? Answer.RouteResult.UNPRICED : Answer.RouteResult.priced(total);
    }
}
