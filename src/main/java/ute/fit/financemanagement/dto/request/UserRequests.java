package ute.fit.financemanagement.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.regex.Pattern;

public final class UserRequests {

    private UserRequests() {
    }

    public record UpdateProfile(
            @NotBlank(message = "Họ tên không được để trống") String name,
            String phone,
            String email) {
    }

    public record ChangePassword(
            @NotBlank(message = "Mật khẩu hiện tại không được để trống") String currentPassword,
            @NotBlank(message = "Mật khẩu mới không được để trống")
            @Size(min = 8, message = "Mật khẩu tối thiểu 8 ký tự") String newPassword) {
    }

    public record CreateSupportTicket(
            @NotBlank(message = "Nội dung phản ánh không được để trống")
            @Size(max = 4096, message = "Phiếu hỗ trợ quá dài") String content) {

        // Mobile prepends context before the blank line. Older clients send just the description.
        private static final Pattern MOBILE_HEADER = Pattern.compile(
                "\\AGia đình: [^\\r\\n]+\\RSự cố: [^\\r\\n]+\\R(?:Tiêu đề: [^\\r\\n]+\\R)?\\R");

        @JsonIgnore
        @AssertTrue(message = "Nội dung phản ánh phải có từ 1 đến 500 ký tự")
        public boolean isDescriptionValid() {
            if (content == null) return true;
            var header = MOBILE_HEADER.matcher(content);
            String description = header.find() ? content.substring(header.end()) : content;
            return !description.isBlank() && description.codePointCount(0, description.length()) <= 500;
        }
    }
}
