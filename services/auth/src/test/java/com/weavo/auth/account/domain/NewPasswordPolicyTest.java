package com.weavo.auth.account.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NewPasswordPolicyTest {
  @Test
  void requiresTenCharactersIncludingAnEnglishLetterNumberAndAsciiPunctuation() {
    assertFalse(NewPasswordPolicy.accepts(""));
    assertFalse(NewPasswordPolicy.accepts("a1!123456"));
    assertFalse(NewPasswordPolicy.accepts("a1!12345😀"));
    assertFalse(NewPasswordPolicy.accepts("가12345678!"));
    assertFalse(NewPasswordPolicy.accepts("abcdEFGHI!"));
    assertFalse(NewPasswordPolicy.accepts("a12345678 "));
    assertFalse(NewPasswordPolicy.accepts("a12345678！"));
    assertTrue(NewPasswordPolicy.accepts("a12345678!"));
    assertTrue(NewPasswordPolicy.accepts("Z12345678~"));
    assertTrue(NewPasswordPolicy.accepts("A1" + "x".repeat(80) + "_"));
  }
}
