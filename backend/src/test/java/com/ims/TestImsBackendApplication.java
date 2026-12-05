package com.ims;

import org.springframework.boot.SpringApplication;

public class TestImsBackendApplication {

	public static void main(String[] args) {
		SpringApplication.from(ImsBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
