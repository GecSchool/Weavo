package com.weavo.auth.account.domain;

import java.util.regex.Pattern;

/** 가입과 비밀번호 초기화에서 새로 설정하는 비밀번호에만 적용한다. */
public final class NewPasswordPolicy {
  private static final Pattern LETTER = Pattern.compile("[A-Za-z]");
  private static final Pattern DIGIT = Pattern.compile("[0-9]");
  private static final Pattern ASCII_PUNCTUATION = Pattern.compile("\\p{Punct}");

  private NewPasswordPolicy() {}

  public static boolean accepts(String password) {
    return password != null
        && password.codePointCount(0, password.length()) >= 10
        && LETTER.matcher(password).find()
        && DIGIT.matcher(password).find()
        && ASCII_PUNCTUATION.matcher(password).find();
  }
}
