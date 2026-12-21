package nl.hinq;

import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.SystemRequestDetails;
import ca.uhn.fhir.rest.server.exceptions.AuthenticationException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class AuthInterceptorTest {

	private HttpServer server;
	private final AtomicReference<String> receivedBody = new AtomicReference<>();
	private String introspectionResponse;
	private volatile long responseDelayMillis;

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/introspect", exchange -> {
			receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			try {
				Thread.sleep(responseDelayMillis);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			byte[] body = introspectionResponse.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(body);
			}
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	private String introspectionUrl() {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/introspect";
	}

	private SystemRequestDetails searchWithToken(String token) {
		SystemRequestDetails request = new AttributeKeepingRequestDetails();
		request.setRestOperationType(RestOperationTypeEnum.SEARCH_TYPE);
		request.setRequestPath("Observation");
		request.addHeader("Authorization", "Bearer " + token);
		return request;
	}

	@Test
	void activeTokenIsIntrospectedAtConfiguredUrl() {
		introspectionResponse = "{\"active\":true}";

		new AuthInterceptor(introspectionUrl()).authenticate(searchWithToken("abc"));

		assertEquals("token=abc", receivedBody.get());
	}

	@Test
	void pagingRequestWithActiveTokenIsAllowed() {
		introspectionResponse = "{\"active\":true}";
		SystemRequestDetails request = searchWithToken("abc");
		request.setRestOperationType(RestOperationTypeEnum.GET_PAGE);

		new AuthInterceptor(introspectionUrl()).authenticate(request);

		assertEquals("token=abc", receivedBody.get());
	}

	@Test
	void inactiveTokenIsRejected() {
		introspectionResponse = "{\"active\":false}";

		AuthInterceptor interceptor = new AuthInterceptor(introspectionUrl());

		assertThrows(AuthenticationException.class, () -> interceptor.authenticate(searchWithToken("abc")));
	}

	@Test
	void activeTokenWithSpacesInJsonIsAllowed() {
		introspectionResponse = "{ \"scope\" : \"x\" ,\n \"active\" :  true }";

		new AuthInterceptor(introspectionUrl()).authenticate(searchWithToken("abc"));

		assertEquals("token=abc", receivedBody.get());
	}

	@ParameterizedTest
	@ValueSource(
			strings = {
				"{\"active\":false,\"claims\":{\"active\":true}}",
				"{\"active\":\"true\"}",
				"{\"active\":1}",
				"{\"sub\":\"x\"}",
				"{\"active\":true",
				"[{\"active\":true}]",
				"not json \"active\":true",
				""
			})
	void tokenIsRejectedUnlessTopLevelActiveIsBooleanTrue(String response) {
		introspectionResponse = response;

		AuthInterceptor interceptor = new AuthInterceptor(introspectionUrl());

		assertThrows(AuthenticationException.class, () -> interceptor.authenticate(searchWithToken("abc")));
	}

	@Test
	void adminTokenIsIntrospectedLikeAnyOtherToken() {
		introspectionResponse = "{\"active\":false}";
		SystemRequestDetails request = searchWithToken("hinq-admin-token");

		AuthInterceptor interceptor = new AuthInterceptor(introspectionUrl());

		assertThrows(AuthenticationException.class, () -> interceptor.authenticate(request));
		assertEquals("token=hinq-admin-token", receivedBody.get());
		assertNull(request.getAttribute("isAdmin"));
	}

	@Test
	void adminTokenCannotWrite() {
		introspectionResponse = "{\"active\":true}";
		SystemRequestDetails request = searchWithToken("hinq-admin-token");
		request.setRestOperationType(RestOperationTypeEnum.CREATE);

		AuthInterceptor interceptor = new AuthInterceptor(introspectionUrl());

		assertThrows(AuthenticationException.class, () -> interceptor.authenticate(request));
	}

	@Test
	void slowIntrospectionTimesOut() {
		introspectionResponse = "{\"active\":true}";
		responseDelayMillis = 3_000;

		AuthInterceptor interceptor = new AuthInterceptor(introspectionUrl(), Duration.ofMillis(200));

		assertTimeoutPreemptively(
				Duration.ofSeconds(2),
				() -> assertThrows(AuthenticationException.class, () -> interceptor.authenticate(searchWithToken("abc"))));
	}

	@Test
	void missingOrBlankUrlFallsBackToDefault() {
		assertEquals(AuthInterceptor.DEFAULT_NUTS_INTROSPECTION_URL, AuthInterceptor.introspectionUrlOrDefault(null));
		assertEquals(AuthInterceptor.DEFAULT_NUTS_INTROSPECTION_URL, AuthInterceptor.introspectionUrlOrDefault(""));
		assertEquals(AuthInterceptor.DEFAULT_NUTS_INTROSPECTION_URL, AuthInterceptor.introspectionUrlOrDefault("  "));
		assertEquals("http://nuts/introspect", AuthInterceptor.introspectionUrlOrDefault(" http://nuts/introspect "));
	}
}
