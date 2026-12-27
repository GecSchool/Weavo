package com.weavo.data.record.domain;

/** 단일 정렬 조건. 값이 같으면 record_id를 같은 방향으로 쓴다. */
public record RecordSort(RecordField field, boolean ascending) {}
