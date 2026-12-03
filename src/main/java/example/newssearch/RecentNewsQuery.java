package example.newssearch;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public record RecentNewsQuery(
        @NotBlank @Size(max = 300) String text,
        @Size(max = 50) List<@NotBlank @Size(max = 300) String> requiredTerms,
        @Min(0) @Max(99) Integer page,
        @Min(1) @Max(10) Integer size
) {
    static final int MAX_WINDOW = 100;
    private static final Pattern PRODUCT_CODE = Pattern.compile(
            "(?<![a-zA-Z0-9-])[a-zA-Z][a-zA-Z0-9-]*[0-9][a-zA-Z0-9-]*(?![a-zA-Z0-9-])");

    public RecentNewsQuery {
        text = text == null ? null : text.strip();
        requiredTerms = requiredTerms == null ? List.of() : requiredTerms;
        page = page == null ? 0 : page;
        size = size == null ? 5 : size;
    }

    boolean allowsVector() {
        return requiredTerms.isEmpty() && text.matches("(?s).*\\s.*");
    }

    long offset() {
        return (long) page * size;
    }

    static List<String> productCodes(String text) {
        return PRODUCT_CODE.matcher(text).results()
                .map(match -> match.group().toLowerCase(Locale.ROOT)).distinct().toList();
    }
}
