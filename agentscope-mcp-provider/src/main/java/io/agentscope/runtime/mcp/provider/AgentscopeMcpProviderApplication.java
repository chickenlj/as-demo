package io.agentscope.runtime.mcp.provider;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

@SpringBootApplication
@EnableDiscoveryClient
public class AgentscopeMcpProviderApplication {

	public static void main(String[] args) {
		SpringApplication.run(AgentscopeMcpProviderApplication.class, args);
	}

}
