package cl.duoc.cometranqui;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CometranquiApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(CometranquiApiApplication.class, args);
    }
}
