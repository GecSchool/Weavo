package com.weavo.ingestion.collection.application;

import java.util.Optional;

/** 설정된 버킷의 객체만 다룬다. 저장소 장애는 예외이며 객체가 없는 것과 구분한다. */
public interface ArtifactStore {
  String bucket();

  Optional<String> read(String key);

  void writeJson(String key, String body);
}
