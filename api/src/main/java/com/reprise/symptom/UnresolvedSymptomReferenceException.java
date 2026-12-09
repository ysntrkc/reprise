package com.reprise.symptom;

final class UnresolvedSymptomReferenceException extends RuntimeException {
  UnresolvedSymptomReferenceException() {
    super("A symptom reference has not resolved");
  }
}
