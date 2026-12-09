package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;

/**
 * The second half of {@code com.reprise.DefaultClientAddressIT}, and two things about it are
 * load-bearing.
 *
 * <p><b>Same annotations, no property overrides</b>, so the two share one cached application
 * context and therefore one {@code MockMvc} bean. That is exactly the condition under which a
 * default address resolved once — when the bean was built — would look perfectly correct in
 * whichever class loaded the context and hand its address to every other class as well. Each of the
 * two asserts its own, so that mistake reds one of them.
 *
 * <p><b>A different package.</b> The stamp is installed by a {@code @BeforeEach} declared on {@code
 * AbstractIntegrationTest}, which is package-private in {@code com.reprise}; every integration test
 * in this project but one lives somewhere else. If JUnit did not run inherited lifecycle methods
 * across a package boundary, {@code currentTestClass} would still name whichever class ran before
 * this one and the address below would be that class's — silently sharing a rate-limit window,
 * which is the whole failure being designed out. So this file is deliberately not next to its
 * sibling.
 *
 * <p>A separate file rather than a nested class because Failsafe selects by file name, {@code
 * **&#47;*IT.java}: a second top-level class inside another file would never run.
 */
@AutoConfigureMockMvc
class DefaultClientAddressPeerIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_stampItsOwnAddress_when_anotherClassSharesTheSameMockMvc() throws Exception {
    // given / when
    MvcResult result = mockMvc.perform(get("/api/v1/probe/whoami")).andReturn();

    // then: equality with THIS class's address is the whole assertion, and it is enough. The
    // address is derived from the running class's name, so no other class in the suite can
    // satisfy it — a default fixed at bean-creation time, or a lifecycle method that never ran
    // here, both leave some other class's address in the request.
    assertThat(result.getRequest().getRemoteAddr()).isEqualTo(clientAddress(0));
  }
}
