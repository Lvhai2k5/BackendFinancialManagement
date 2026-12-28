package ute.fit.financemanagement.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ute.fit.financemanagement.enums.OtpPurpose;
import ute.fit.financemanagement.exception.ApiException;

class MailServiceTest {
    private final JavaMailSender smtp = mock(JavaMailSender.class);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final MailService service = new MailService(smtp, "sender@example.org", "FinNest",
            "brevo", "test-key", "", builder.build());
    private final MailService mailjet = new MailService(smtp, "sender@example.org", "FinNest",
            "mailjet", "test-key", "test-secret", builder.build());

    @Test
    void sendsOtpThroughHttps() {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("api-key", "test-key"))
                .andExpect(jsonPath("$.sender.email").value("sender@example.org"))
                .andExpect(jsonPath("$.to[0].email").value("recipient@example.org"))
                .andExpect(jsonPath("$.textContent").isString())
                .andRespond(withStatus(HttpStatus.CREATED));
        service.sendOtp("recipient@example.org", "123456", OtpPurpose.REGISTER, 5);
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test
    void rejectsFailedDelivery() {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThrows(ApiException.class,
                () -> service.sendOtp("recipient@example.org", "123456", OtpPurpose.RESET_PASSWORD, 5));
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test
    void rejectsMissingKeyInsteadOfLoggingOtp() {
        assertThrows(IllegalStateException.class,
                () -> new MailService(smtp, "sender@example.org", "FinNest", "brevo", "", "", builder.build()));
    }

    @Test
    void sendsMailjetOtpWithBasicAuth() {
        server.expect(requestTo("https://api.mailjet.com/v3.1/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic " + HttpHeaders.encodeBasicAuth("test-key", "test-secret", null)))
                .andExpect(jsonPath("$.Messages[0].From.Email").value("sender@example.org"))
                .andExpect(jsonPath("$.Messages[0].To[0].Email").value("recipient@example.org"))
                .andExpect(jsonPath("$.Messages[0].TextPart").isString())
                .andExpect(jsonPath("$.Messages[0].HTMLPart").isString())
                .andRespond(withSuccess("{\"Messages\":[{\"Status\":\"success\"}]}", MediaType.APPLICATION_JSON));
        mailjet.sendOtp("recipient@example.org", "123456", OtpPurpose.REGISTER, 5);
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test
    void rejectsMailjetMessageErrorEvenWhenHttpSucceeds() {
        server.expect(requestTo("https://api.mailjet.com/v3.1/send"))
                .andRespond(withSuccess("{\"Messages\":[{\"Status\":\"error\"}]}", MediaType.APPLICATION_JSON));
        var failure = assertThrows(ApiException.class,
                () -> mailjet.sendOtp("recipient@example.org", "123456", OtpPurpose.RESET_PASSWORD, 5));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatus());
        server.verify();
    }

    @Test
    void rejectsMissingMailjetSecret() {
        assertThrows(IllegalStateException.class,
                () -> new MailService(smtp, "sender@example.org", "FinNest", "mailjet", "test-key", "", builder.build()));
    }
}
