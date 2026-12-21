package nl.hinq;

import ca.uhn.fhir.interceptor.api.Hook;
import ca.uhn.fhir.interceptor.api.Pointcut;
import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.RequestDetails;
import ca.uhn.fhir.rest.server.exceptions.AuthenticationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

@Slf4j
public class AuthInterceptor {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	static final String DEFAULT_NUTS_INTROSPECTION_URL =
			"http://hinq-interop-services-nuts-internal.acc-hinq-interop-network-services.svc.cluster.local/internal/auth/v2/accesstoken/introspect";

	// Applies to connecting and to the whole request, so an unreachable Nuts node fails a request
	// quickly instead of holding a server thread until the TCP connect gives up.
	static final Duration DEFAULT_INTROSPECTION_TIMEOUT = Duration.ofSeconds(5);

	private final String introspectionUrl;
	private final Duration timeout;
	private final HttpClient httpClient;

	// HAPI creates custom interceptors by reflection, outside Spring, so configuration comes from the environment.
	public AuthInterceptor() {
		this(introspectionUrlOrDefault(System.getenv("NUTS_INTROSPECTION_URL")));
	}

	AuthInterceptor(String introspectionUrl) {
		this(introspectionUrl, DEFAULT_INTROSPECTION_TIMEOUT);
	}

	AuthInterceptor(String introspectionUrl, Duration timeout) {
		this.introspectionUrl = introspectionUrl;
		this.timeout = timeout;
		this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
		log.info("Nuts token introspection URL: {} (timeout {})", introspectionUrl, timeout);
	}

	// An empty or blank value (e.g. a variable declared without a value) counts as unset.
	static String introspectionUrlOrDefault(String configured) {
		return configured == null || configured.isBlank() ? DEFAULT_NUTS_INTROSPECTION_URL : configured.trim();
	}

	@Hook(Pointcut.SERVER_INCOMING_REQUEST_POST_PROCESSED)
	public void authenticate(RequestDetails requestDetails) {
		if (Objects.equals(requestDetails.getRestOperationType(), RestOperationTypeEnum.METADATA)) {
			log.info("Metadata endpoint reached: {}", requestDetails.getRequestPath());
			return;
		}

		String authorizationHeader = requestDetails.getHeader("Authorization");

		if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
			throw new AuthenticationException("Missing or invalid Authorization header");
		}

		String token = authorizationHeader.substring("Bearer ".length()).trim();

		// GET_PAGE is following a search's paging link (?_getpages=...).
		boolean isSearchReadOrPage =
				Objects.equals(requestDetails.getRestOperationType(), RestOperationTypeEnum.SEARCH_TYPE)
						|| Objects.equals(requestDetails.getRestOperationType(), RestOperationTypeEnum.READ)
						|| Objects.equals(requestDetails.getRestOperationType(), RestOperationTypeEnum.GET_PAGE);
		if (!isSearchReadOrPage) {
			log.error(
					"Token authentication is only allowed for search, read and paging operations. Request [{}] with operation type [{}] is not allowed.",
					requestDetails.getRequestPath(),
					requestDetails.getRestOperationType());
			throw new AuthenticationException(
					"Only search, read and paging operations are allowed with token authentication");
		}

		try {
			String formData = "token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);

			HttpRequest introspectionRequest = HttpRequest.newBuilder()
					.uri(URI.create(introspectionUrl))
					.timeout(timeout)
					.header("Content-Type", "application/x-www-form-urlencoded")
					.POST(HttpRequest.BodyPublishers.ofString(formData))
					.build();

			HttpResponse<String> introspectionResponse =
					httpClient.send(introspectionRequest, HttpResponse.BodyHandlers.ofString());

			if (introspectionResponse.statusCode() != 200) {
				log.warn("Introspection endpoint returned HTTP {}", introspectionResponse.statusCode());
				throw new AuthenticationException("Token introspection failed");
			}

			String responseBody = introspectionResponse.body();
			log.debug("Introspection response for request [{}]: {}", requestDetails.getRequestPath(), responseBody);

			if (!isTokenActive(responseBody)) {
				throw new AuthenticationException("Token is not active");
			}

			log.debug("Token successfully validated for request: {}", requestDetails.getRequestPath());

		} catch (AuthenticationException e) {
			throw e;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			log.error("Token introspection interrupted", e);
			throw new AuthenticationException("Token introspection was interrupted");
		} catch (Exception e) {
			log.error("Token introspection error", e);
			throw new AuthenticationException("Token introspection error: " + e.getMessage());
		}
	}

	// RFC 7662: only a top-level boolean "active": true counts. Malformed JSON counts as inactive.
	private boolean isTokenActive(String responseBody) {
		if (responseBody == null || responseBody.isBlank()) {
			return false;
		}
		try {
			JsonNode active = OBJECT_MAPPER.readTree(responseBody).get("active");
			return active != null && active.isBoolean() && active.booleanValue();
		} catch (JsonProcessingException e) {
			log.warn("Introspection response is not valid JSON");
			return false;
		}
	}
}
