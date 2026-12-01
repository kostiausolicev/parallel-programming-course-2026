package lab3.stage1;

import java.util.ArrayList;
import java.util.List;

public final class SearchResult {
    static final int NO_FLIGHT = -1;
    private static final int TOP_LIMIT = 10;

    private long count;
    private final List<Route> top = new ArrayList<>(TOP_LIMIT);

    public long count() {
        return count;
    }

    List<Route> topRoutes() {
        return List.copyOf(top);
    }

    void addCount(long routes) {
        count += routes;
    }

    /**
     * Быстрая проверка.
     * Если в списке больше TOP_LIMIT записей или цена последнего маршрута ниже пердаваемой,
     * то мы не будем пытаться вмерджить этот маршрут в массив
     */
    boolean canFitPrice(long price) {
        return top.size() < TOP_LIMIT || price <= top.getLast().price();
    }

    /** Вставляет маршрут на его место в рейтинге, если он входит в десятку лучших. */
    void consider(long price, int duration, int first, int second, int third) {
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
    void merge(SearchResult other) {
        count += other.count;
        for (Route route : other.top) {
            consider(route.price(), route.duration(), route.first(), route.second(), route.third());
        }
    }

    record Route(long price, int duration, int first, int second, int third) {
        /** Форматирует ID рейсов маршрута через дефис в порядке перелётов. */
        String flightIds() {
            if (second == NO_FLIGHT) {
                return Integer.toString(first);
            }
            if (third == NO_FLIGHT) {
                return first + "-" + second;
            }
            return first + "-" + second + "-" + third;
        }
    }
}
