package nl.hinq;

import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.SystemRequestDetails;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class SearchNarrowInterceptorTest {

	@Test
	void isAdminAttributeNoLongerSkipsTheCheck() {
		SystemRequestDetails request = new AttributeKeepingRequestDetails();
		request.setRestOperationType(RestOperationTypeEnum.SEARCH_TYPE);
		request.setResourceName("Observation");
		request.setAttribute("isAdmin", true);

		SearchNarrowInterceptor interceptor = new SearchNarrowInterceptor();

		assertThrows(IllegalArgumentException.class, () -> interceptor.resourceCreated(request));
	}
}
