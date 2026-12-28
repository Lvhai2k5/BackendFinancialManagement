package ute.fit.financemanagement.service;

import jakarta.mail.internet.MimeMessage;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ute.fit.financemanagement.enums.OtpPurpose;
import ute.fit.financemanagement.exception.ApiException;

/** Gửi OTP qua SMTP hoặc Brevo HTTPS, tùy cấu hình môi trường. */
@Slf4j
@Service
public class MailService {

    private final JavaMailSender mailSender;
    private final String username;
    private final String fromName;
    private final boolean brevo;
    private final String apiKey;
    private final RestClient client;

    @Autowired
    public MailService(JavaMailSender mailSender,
                       @Value("${spring.mail.username:}") String username,
                       @Value("${app.mail.from-name:FinNest}") String fromName,
                       @Value("${app.mail.provider:smtp}") String provider,
                       @Value("${app.mail.brevo-key:}") String apiKey) {
        this(mailSender, username, fromName, provider, apiKey, createClient());
    }

    private static RestClient createClient() {
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder().requestFactory(factory).build();
    }

    MailService(JavaMailSender mailSender, String username, String fromName, String provider,
                String apiKey, RestClient client) {
        this.mailSender = mailSender;
        this.username = username == null ? "" : username.trim();
        this.fromName = fromName;
        this.brevo = "brevo".equalsIgnoreCase(provider.trim());
        if (!brevo && !"smtp".equalsIgnoreCase(provider.trim())) {
            throw new IllegalArgumentException("MAIL_PROVIDER phải là smtp hoặc brevo");
        }
        this.apiKey = apiKey.trim();
        if (brevo && (this.username.isEmpty() || this.apiKey.isEmpty())) {
            throw new IllegalStateException("Brevo yêu cầu MAIL_USERNAME và BREVO_API_KEY");
        }
        this.client = client;
    }

    public boolean isEnabled() {
        return !username.isEmpty();
    }

    public void sendOtp(String toEmail, String code, OtpPurpose purpose, long ttlMinutes) {
        String action = purpose == OtpPurpose.REGISTER ? "xác thực đăng ký tài khoản" : "đặt lại mật khẩu";
        String subject = "[" + fromName + "] Mã OTP " + action;
        String html = """
                <div style="font-family:Arial,Helvetica,sans-serif;max-width:480px;margin:auto;padding:24px;\
                background:#fff8f5;border-radius:16px">
                  <h2 style="color:#95473b;margin:0 0 8px">%s</h2>
                  <p style="color:#544340">Mã OTP để %s của bạn là:</p>
                  <p style="font-size:34px;letter-spacing:8px;font-weight:700;color:#201b18;margin:16px 0">%s</p>
                  <p style="color:#544340">Mã có hiệu lực trong <b>%d phút</b>. Tuyệt đối không chia sẻ mã này cho bất kỳ ai.</p>
                  <p style="color:#87726f;font-size:12px">Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email.</p>
                </div>
                """.formatted(fromName, action, code, ttlMinutes);
        String text = "Mã OTP " + action + " của bạn là: " + code + " (hiệu lực " + ttlMinutes + " phút).";
        try {
            if (brevo) {
                client.post()
                        .uri("https://api.brevo.com/v3/smtp/email")
                        .header("api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("sender", Map.of("name", fromName, "email", username),
                                "to", List.of(Map.of("email", toEmail)), "subject", subject,
                                "textContent", text, "htmlContent", html))
                        .retrieve().toBodilessEntity();
            } else {
                MimeMessage message = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
                helper.setFrom(username, fromName);
                helper.setTo(toEmail);
                helper.setSubject(subject);
                helper.setText(text, html);
                mailSender.send(message);
            }
            log.info("[Mail] Đã gửi OTP {}", purpose);
        } catch (Exception e) {
            log.error("[Mail] Gửi OTP thất bại: {}", e instanceof RestClientResponseException response
                    ? response.getStatusCode() : e.getClass().getSimpleName());
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Không gửi được email OTP, vui lòng thử lại sau.");
        }
    }
}
