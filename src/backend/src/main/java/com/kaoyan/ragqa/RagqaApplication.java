package com.kaoyan.ragqa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RagqaApplication {

	public static void main(String[] args) {
		SpringApplication.run(RagqaApplication.class, args);
	}

}
