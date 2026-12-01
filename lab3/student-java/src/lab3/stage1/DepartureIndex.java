package lab3.stage1;

import lab3.Schedule;

import java.util.Arrays;

final class DepartureIndex {
    static final long[] NO_DEPARTURES = new long[0];

    private final long[][] byAirport;
    private final long[][][] bySegment;

    /** Строит отсортированные по вылету списки для каждого аэропорта и каждой пары аэропортов. */
    DepartureIndex(Schedule schedule) {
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

    long[] from(int airport) {
        return byAirport[airport];
    }

    long[] between(int origin, int destination) {
        return bySegment[origin][destination];
    }

    /** Находит позицию первого рейса с вылетом в указанную минуту или позже. */
    static int lowerBound(long[] flights, int minute) {
        int position = Arrays.binarySearch(flights, departureKey(minute, 0));
        return position >= 0 ? position : -position - 1;
    }

    static int flightId(long key) {
        return (int) key;
    }

    // В старших битах хранится время вылета, в младших — ID рейса.
    private static long departureKey(int minute, int flightId) {
        return ((long) minute << Integer.SIZE) | flightId;
    }
}
