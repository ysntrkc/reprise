package com.reprise.symptom;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class SymptomAccountPurger implements AccountPurger {

  private final SymptomEntryRepository entries;
  private final SymptomIssueRepository issues;

  @Override
  public int order() {
    return 1;
  }

  @Override
  public int purgeUser(UUID userId) {
    int entryCount = entries.purgeForUser(userId);
    log.info("userId={} table=symptom_entries rowCount={}", userId, entryCount);
    int issueCount = issues.purgeForUser(userId);
    log.info("userId={} table=symptom_issues rowCount={}", userId, issueCount);
    return entryCount + issueCount;
  }
}
