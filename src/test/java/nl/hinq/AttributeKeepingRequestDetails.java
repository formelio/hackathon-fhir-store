package nl.hinq;

import ca.uhn.fhir.rest.api.server.SystemRequestDetails;

import java.util.HashMap;
import java.util.Map;

/** {@link SystemRequestDetails} drops attributes; the interceptors pass state through them, so tests need them kept. */
class AttributeKeepingRequestDetails extends SystemRequestDetails {

	private final Map<String, Object> attributes = new HashMap<>();

	@Override
	public Object getAttribute(String theAttributeName) {
		return attributes.get(theAttributeName);
	}

	@Override
	public void setAttribute(String theAttributeName, Object theAttributeValue) {
		attributes.put(theAttributeName, theAttributeValue);
	}
}
