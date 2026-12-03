package example.newssearch;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("news.search")
public record NewsSearchProperties(
        boolean indexingEnabled,
        boolean vectorEnabled,
        @DefaultValue("http://news-opensearch:9200") @NotBlank String openSearchUrl,
        @DefaultValue("http://news-embedding:80") @NotBlank String embeddingUrl,
        @DefaultValue("example-news-v1") @Pattern(regexp = "[a-z][a-z0-9_-]{0,79}") String index,
        @DefaultValue("0.65") @DecimalMin("0.0") @DecimalMax("1.0") double minVectorScore,
        @DefaultValue("2200") @Min(500) @Max(3000) int embeddingQueryTimeoutMs,
        @DefaultValue("4") @Min(1) @Max(16) int embeddingHalfBatch
) {
}
