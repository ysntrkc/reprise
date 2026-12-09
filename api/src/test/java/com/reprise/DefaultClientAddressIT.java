package com.reprise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Guards the stamp {@link AbstractIntegrationTest} puts on every MockMvc request, which is the one
 * thing standing between this suite and the shared rate-limit window described there. It used to be
 * opt-in, and twice the opt-in was forgotten.
 *
 * <p>The assertion reads {@code MvcResult.getRequest()} rather than an endpoint, because that is
 * the request object MockMvc actually dispatched — post-processors already applied — so it observes
 * the stamp itself and needs no handler, no account and no authenticated caller. The path is
 * irrelevant and the 401 it answers with is not read.
 *
 * <p>Its other half is {@code com.reprise.config.DefaultClientAddressPeerIT}, and the pair is the
 * point: {@code MockMvc} is one bean in a context several test classes share, so a default computed
 * when that bean was built would hand every one of those classes the address of whichever ran
 * first. Each of the two asserts its <em>own</em> address, so that mistake fails in one of them.
 * The sibling sits in another package for a second reason of its own — see its javadoc.
 */
@AutoConfigureMockMvc
class DefaultClientAddressIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_stampThisClassesOwnAddress_when_theRequestDoesNotAskForOne() throws Exception {
    // given / when: no .with(asClient(...)), the way a newly written test would have it
    MvcResult result = mockMvc.perform(get("/api/v1/probe/whoami")).andReturn();

    // then: not MockMvc's shared 127.0.0.1, which is one rate-limit budget for the whole suite
    assertThat(result.getRequest().getRemoteAddr()).isEqualTo(clientAddress(0));
  }

  @Test
  void should_keepTheRequestedAddress_when_aTestNamesACallerOfItsOwn() throws Exception {
    // given / when: the tests that prove one caller's exhaustion leaves another untouched depend
    // on this — an explicit stamp has to beat the default rather than be overwritten by it
    MvcResult result = mockMvc.perform(get("/api/v1/probe/whoami").with(asClient(7))).andReturn();

    // then
    assertThat(result.getRequest().getRemoteAddr())
        .isEqualTo(clientAddress(7))
        .isNotEqualTo(clientAddress(0));
  }
}
