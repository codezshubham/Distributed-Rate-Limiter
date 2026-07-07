package com.systemdesign.ratelimiter;

import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.model.TargetType;
import com.systemdesign.ratelimiter.repository.RateLimitRuleRepository;
import com.systemdesign.ratelimiter.service.store.InMemoryRateLimitStateStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"spring.datasource.url=jdbc:h2:mem:ratelimiter-test;DB_CLOSE_DELAY=-1",
		"app.ratelimiter.redis-enabled=false",
		"app.ratelimiter.seed-default-rules=false"
})
class RatelimiterApplicationTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private RateLimitRuleRepository rateLimitRuleRepository;

	@Autowired
	private InMemoryRateLimitStateStore inMemoryRateLimitStateStore;

	@BeforeEach
	void setUp() {
		inMemoryRateLimitStateStore.clear();
		rateLimitRuleRepository.deleteAll();
		rateLimitRuleRepository.save(RateLimitRule.tokenBucket(
				"Global Token Bucket",
				TargetType.IP,
				"*",
				null,
				10,
				60,
				new BigDecimal("0.10"),
				10,
				false,
				true
		));
		rateLimitRuleRepository.save(RateLimitRule.tokenBucket(
				"Test Search Token Bucket",
				TargetType.IP,
				"10.0.0.3",
				"/api/search",
				2,
				60,
				new BigDecimal("0.01"),
				2,
				false,
				true
		));
		rateLimitRuleRepository.save(RateLimitRule.slidingWindow(
				"Login Sliding Window",
				TargetType.ENDPOINT,
				"/api/auth/login",
				"/api/auth/login",
				2,
				60,
				true,
				true
		));
	}

	@Test
	void contextLoads() {
	}

	@Test
	void productsEndpointReturnsSampleData() throws Exception {
		mockMvc.perform(get("/api/products").with(remoteAddr("10.0.0.1")))
				.andExpect(status().isOk())
				.andExpect(header().string("X-RateLimit-Limit", "10"))
				.andExpect(jsonPath("$[0].name").value("Mechanical Keyboard"));
	}

	@Test
	void loginEndpointAcceptsRequest() throws Exception {
		mockMvc.perform(post("/api/auth/login")
						.with(remoteAddr("10.0.0.2"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{
								  "username": "demo-user",
								  "password": "secret"
								}
								"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.token").isString())
				.andExpect(jsonPath("$.roles[0]").value("USER"));
	}

	@Test
	void slidingWindowBlocksThirdLoginAttemptWithinWindow() throws Exception {
		RequestPostProcessor client = remoteAddr("10.0.0.4");

		mockMvc.perform(post("/api/auth/login")
						.with(client)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{
								  "username": "demo-user",
								  "password": "secret"
								}
								"""))
				.andExpect(status().isOk())
				.andExpect(header().string("X-RateLimit-Rule", "Login Sliding Window"));

		mockMvc.perform(post("/api/auth/login")
						.with(client)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{
								  "username": "demo-user",
								  "password": "secret"
								}
								"""))
				.andExpect(status().isOk());

		mockMvc.perform(post("/api/auth/login")
						.with(client)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{
								  "username": "demo-user",
								  "password": "secret"
								}
								"""))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().string("X-RateLimit-Limit", "2"))
				.andExpect(header().string("X-RateLimit-Rule", "Login Sliding Window"))
				.andExpect(jsonPath("$.message").value("Too many requests"));
	}

	@Test
	void tokenBucketBlocksThirdRequestWhenCapacityIsExhausted() throws Exception {
		RequestPostProcessor client = remoteAddr("10.0.0.3");

		mockMvc.perform(get("/api/search").with(client))
				.andExpect(status().isOk())
				.andExpect(header().string("X-RateLimit-Remaining", "1"));

		mockMvc.perform(get("/api/search").with(client))
				.andExpect(status().isOk())
				.andExpect(header().string("X-RateLimit-Remaining", "0"));

		mockMvc.perform(get("/api/search").with(client))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().string("X-RateLimit-Limit", "2"))
				.andExpect(header().exists("Retry-After"))
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.message").value("Too many requests"));
	}

	private static RequestPostProcessor remoteAddr(String remoteAddress) {
		return request -> {
			request.setRemoteAddr(remoteAddress);
			return request;
		};
	}

}
