package example.newssearch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class NewsSearchApplication {
    public static void main(String[] args) {
        SpringApplication.run(NewsSearchApplication.class, args);
    }
}
