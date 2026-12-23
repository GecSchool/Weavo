package com.weavo.auth.verification.infrastructure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;

@ExtendWith(MockitoExtension.class)
class MailClientTest {
  private static final String FROM = "noreply@weavo.test";
  private static final String TO = "signup@example.com";

  @Mock private ObjectProvider<MailSender> senders;
  @Mock private MailSender sender;

  @Test
  void deliversSignupCodeWithLeadingZeroToRequestedAddress() {
    when(senders.getIfAvailable()).thenReturn(sender);
    new MailClient(senders, FROM).sendSignupCode(TO, "012345");

    var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(sender).send(message.capture());
    assertEquals(FROM, message.getValue().getFrom());
    assertArrayEquals(new String[] {TO}, message.getValue().getTo());
    assertTrue(message.getValue().getText().contains("012345"));
    assertTrue(message.getValue().getText().contains("5분"));
  }

  @Test
  void sendsResetInstructionsSeparatelyFromSignup() {
    when(senders.getIfAvailable()).thenReturn(sender);
    new MailClient(senders, FROM).sendResetCode(TO, "012345");
    var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(sender).send(message.capture());
    assertTrue(message.getValue().getSubject().contains("비밀번호 초기화"));
    assertTrue(message.getValue().getText().contains("012345"));
    assertTrue(message.getValue().getText().contains("5분"));
  }

  @Test
  void propagatesProviderFailure() {
    when(senders.getIfAvailable()).thenReturn(sender);
    var failure = new MailSendException("발송 실패");
    doThrow(failure).when(sender).send(any(SimpleMailMessage.class));
    var client = new MailClient(senders, FROM);
    assertSame(
        failure, assertThrows(MailSendException.class, () -> client.sendSignupCode(TO, "012345")));
  }

  @Test
  void rejectsMissingSenderOrFromAddress() {
    var client = new MailClient(senders, FROM);
    assertThrows(MailSendException.class, () -> client.sendSignupCode(TO, "012345"));

    when(senders.getIfAvailable()).thenReturn(sender);
    var missingFrom = new MailClient(senders, " ");
    assertThrows(MailSendException.class, () -> missingFrom.sendSignupCode(TO, "012345"));
    verifyNoInteractions(sender);
  }
}
