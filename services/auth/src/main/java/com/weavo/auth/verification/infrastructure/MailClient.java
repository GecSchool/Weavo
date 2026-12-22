package com.weavo.auth.verification.infrastructure;

import com.weavo.auth.verification.domain.VerificationWindow;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;

@Component
public class MailClient {
  private final ObjectProvider<MailSender> senders;
  private final String from;

  public MailClient(ObjectProvider<MailSender> senders, @Value("${weavo.mail.from:}") String from) {
    this.senders = senders;
    this.from = from;
  }

  public void sendSignupCode(String email, String code) {
    MailSender sender = senders.getIfAvailable();
    if (sender == null || from.isBlank()) {
      throw new MailSendException("인증 메일 발송 설정이 필요합니다.");
    }

    var message = new SimpleMailMessage();
    message.setFrom(from);
    message.setTo(email);
    message.setSubject("[Weavo] 회원가입 이메일 인증");
    message.setText(
        "회원가입 인증번호는 %s입니다. 발급 후 %d분 이내에 입력해 주세요."
            .formatted(code, VerificationWindow.CODE_TTL.toMinutes()));
    sender.send(message);
  }
}
