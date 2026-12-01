package lab3.stage1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public record SearchQuery(int number, String from, String to, int day) {
    public static List<SearchQuery> read(Path file) throws IOException {
        List<SearchQuery> queries = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            if (!line.isBlank()) {
                String[] fields = line.strip().split("\\s+");
                queries.add(new SearchQuery(queries.size() + 1, fields[0], fields[1], Integer.parseInt(fields[2])));
            }
        }
        return queries;
    }
}
