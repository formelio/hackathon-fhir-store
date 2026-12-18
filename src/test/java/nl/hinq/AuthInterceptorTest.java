package nl.hinq;

import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.SystemRequestDetails;
import ca.uhn.fhir.rest.server.exceptions.AuthenticationException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthInterceptorTest {

	private HttpServer server;
	private final AtomicReference<String> receivedBody = new AtomicReference<>();
	private String introspectionResponse;

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/introspect", exchange -> {
			receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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
		SystemRequestDetails request = new SystemRequestDetails();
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
}
