package com.reprise.exercise;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.catalog.CatalogEntry;

import lombok.RequiredArgsConstructor;

/**
 * The writes the catalogue import makes, and the transaction each one runs in.
 *
 * <p><b>Its own bean, and that is the point of it.</b> {@code CatalogImportJob} reads the feed and
 * decides what to do with it; these two methods do it. Keeping them there as package-private
 * helpers is what the plan first described, and {@code @Transactional} on a method called from
 * another method of the same instance is a silent no-op — the call never leaves the object, so it
 * never passes the proxy that would open a transaction. The annotation would have sat in the source
 * looking load-bearing while {@link #retireMissing} failed outright for want of a transaction and
 * every chunk fell back to whatever boundary {@code saveAll} happened to open. A second bean is the
 * cheapest way to make the annotation mean what it says.
 *
 * <p>It also puts the writes on the right side of a package boundary. {@link ExerciseRepository}
 * and {@link NameNormalizer} are package-private, and {@code com.reprise.exercise.catalog} can name
 * neither; this class is in the package that owns both, so nothing has to be widened for the
 * importer's sake. {@code ExerciseFilterService} answered the same question the same way.
 *
 * <p>Public, unlike {@code ExerciseCatalogService}, for that cross-package caller alone — and the
 * methods are public for the usual reason: Spring computes no transaction attribute for a
 * non-public method.
 */
@Service
@RequiredArgsConstructor
public class CatalogImportService {

  private static final Logger LOG = LoggerFactory.getLogger(CatalogImportService.class);

  private final ExerciseRepository exerciseRepository;
  private final Clock clock;

  /**
   * What one chunk did. Three counts rather than one total, because an import that inserted 870
   * rows and one that updated 870 are very different events and a single number cannot tell them
   * apart.
   */
  public record Counts(int inserted, int updated, int skipped) {}

  /**
   * Writes one chunk of the feed: a row already in the catalogue is updated, one that is not is
   * inserted, and either way {@code deleted_at} is cleared so an entry that vanished upstream and
   * came back is undeleted.
   *
   * <p><b>A transaction per chunk rather than one around the whole import.</b> 870 rows in a single
   * transaction holds locks across the entire feed, and the deployment is a single instance serving
   * users while this runs. The price is that a failure part way through leaves the earlier chunks
   * committed, which is the wanted trade: a partially refreshed catalogue still serves, and the
   * next run completes it.
   *
   * <p><b>An entry with no id, and two entries sharing one, are refused</b> by {@link
   * #requireUsableIds}, which is also what keeps the counts below honest — see there.
   */
  @Transactional
  public Counts upsert(ExerciseSource source, List<CatalogEntry> chunk) {
    requireCatalogueSource(source);
    requireUsableIds(chunk);
    Map<String, Exercise> existing = existingRowsFor(source, chunk);
    Set<String> takenElsewhere =
        exerciseRepository.findLiveCatalogueNamesOfOtherSources(
            source, chunk.stream().map(entry -> NameNormalizer.normalize(entry.name())).toList());
    List<Exercise> rows = new ArrayList<>(chunk.size());
    int updated = 0;
    int skipped = 0;
    for (CatalogEntry entry : chunk) {
      Exercise row = existing.get(entry.externalId());
      boolean collides = takenElsewhere.contains(NameNormalizer.normalize(entry.name()));
      if (row == null && collides) {
        skipped++;
        continue;
      }
      if (row == null) {
        row = newCatalogueRow(source, entry.externalId());
      } else {
        updated++;
        warnOnExistingCollision(source, entry, collides);
      }
      apply(entry, row);
      rows.add(row);
    }
    exerciseRepository.saveAll(rows);
    return new Counts(rows.size() - updated, updated, skipped);
  }

  /** How many catalogue rows are serving right now. */
  @Transactional(readOnly = true)
  public long countLiveCatalogueRows(ExerciseSource source) {
    requireCatalogueSource(source);
    return exerciseRepository.countByOwnerIdIsNullAndSourceAndDeletedAtIsNull(source);
  }

  /**
   * Tombstones every live catalogue row the feed no longer carries.
   *
   * <p><b>An empty set is refused, not obeyed.</b> It names every live catalogue row for
   * retirement, which is a catalogue wipe — the outcome {@code CatalogImportJob} already declines
   * to reach by refusing the pass for an empty feed. That refusal is a policy about feeds and lives
   * with the job; this one is a precondition on a method that is public on a public class, because
   * it has to cross a package boundary. Without it, any future caller in any package could empty
   * the catalogue with a plausible-looking call and the only thing standing in the way would be a
   * sentence of javadoc.
   *
   * <p>Thrown rather than silently declined, deliberately. A method that quietly did nothing for
   * one input would leave every caller unable to tell "nothing needed retiring" from "I was
   * ignored" — which is the reason the job's own refusal is a WARN and not a shrug.
   *
   * <p>The read and the write share a transaction so the set of ids being retired describes one
   * state of the table rather than two. {@code @Transactional} is not decoration here: a
   * {@code @Modifying} query has no transaction of its own, and without one this throws {@code
   * TransactionRequiredException}.
   *
   * <p><b>An id that is null or blank is refused for the same reason.</b> It equals no live row's
   * external id, so it spares nothing — a set whose members are all unusable names every live row
   * for retirement exactly as an empty one does, while being large enough to pass the check above.
   * {@link #requireUsableIds} keeps such a feed from reaching the import at all; this keeps the
   * emptiness guard from being one that a caller can step around by handing over a null.
   *
   * @param presentExternalIds the ids the feed carried, as a set because it is asked once per live
   *     catalogue row
   * @throws IllegalArgumentException if it is empty, or carries an id that is null or blank
   */
  @Transactional
  public int retireMissing(ExerciseSource source, Set<String> presentExternalIds) {
    requireCatalogueSource(source);
    if (presentExternalIds.isEmpty()) {
      throw new IllegalArgumentException(
          "refusing to retire against an empty set of external ids: that is every live catalogue"
              + " row, and an empty feed is not an instruction to empty the catalogue");
    }
    if (presentExternalIds.stream().anyMatch(id -> id == null || id.isBlank())) {
      throw new IllegalArgumentException(
          "refusing to retire against a set carrying an external id that is null or blank: it"
              + " matches no catalogue row, so it spares none");
    }
    List<String> gone =
        exerciseRepository.findLiveCatalogueExternalIds(source).stream()
            .filter(externalId -> !presentExternalIds.contains(externalId))
            .toList();
    return gone.isEmpty()
        ? 0
        : exerciseRepository.tombstoneCatalogueRows(source, gone, clock.instant());
  }

  /**
   * Refuses a batch of feed entries whose ids cannot key the catalogue: an id that is absent, and
   * an id that appears more than once.
   *
   * <h2>An entry with no id</h2>
   *
   * <p><b>Because the row it would write can never be reached again.</b> {@code external_id} is the
   * only handle the catalogue has on a feed entry, and a row that carries none is invisible to both
   * passes of the import: {@link ExerciseRepository#findByOwnerIdIsNullAndSourceAndExternalIdIn}
   * can never match it, because {@code IN (…, NULL)} is never true in SQL, and {@link
   * ExerciseRepository#findLiveCatalogueExternalIds} leaves it out of the retirement pass. So it is
   * inserted, never updated and never retired — and the next weekly run inserts it again. The
   * catalogue grows one permanent duplicate per week, and nothing in the import ever removes one.
   *
   * <p>A missing id is also the one input that turns the retirement pass into a catalogue wipe. A
   * feed of a single unidentified entry yields a set of one, so {@link #retireMissing}'s empty-set
   * guard does not fire, and its only member equals no live row's external id — so every live row
   * is "missing from the feed" and all of them are tombstoned. That guard is repeated there in the
   * terms that reach it, but this is where it is cheapest to catch.
   *
   * <p>Blank is refused with null. A whitespace id is not a key either, and admitting it would only
   * move the problem into a column where it is harder to see.
   *
   * <h2>An id that repeats</h2>
   *
   * <p>A repeated id would insert twice on the first run or overwrite one managed row on later
   * runs, silently choosing the last entry and misreporting counts.
   *
   * <p>Refused rather than deduplicated: a feed carrying one id twice is describing two different
   * exercises under one identity, and there is no reading of that a machine can pick. The import
   * fails, {@code sweep} logs it at WARN, and last week's catalogue goes on serving until somebody
   * looks.
   *
   * <p>Public and static because {@code CatalogImportJob} checks the <em>whole feed</em> with it
   * before chunking: a pair split across the 500-row boundary would otherwise land in two different
   * chunks, pass both per-chunk checks, and be back to last-one-wins — with the outcome depending
   * on where the boundary happened to fall. The per-chunk call inside {@link #upsert} then holds
   * for any other caller, exactly as {@link #retireMissing}'s own precondition does.
   *
   * @throws IllegalArgumentException naming every entry with no id, then every id that repeats
   */
  public static void requireUsableIds(List<CatalogEntry> records) {
    // Named by whatever the entry does have, since the field that would identify it is the one
    // that is missing. A name is not unique and is not meant to be: it only has to be enough for
    // an operator to find the entry in the feed.
    List<String> unidentified =
        records.stream()
            .filter(entry -> entry.externalId() == null || entry.externalId().isBlank())
            .map(entry -> String.valueOf(entry.name()))
            .toList();
    if (!unidentified.isEmpty()) {
      throw new IllegalArgumentException(
          "the catalogue feed carries entries with no external id, named: " + unidentified);
    }
    Set<String> seen = new HashSet<>(Math.max(16, records.size() * 2));
    List<String> repeated =
        records.stream()
            .map(CatalogEntry::externalId)
            .filter(id -> !seen.add(id))
            .distinct()
            .toList();
    if (!repeated.isEmpty()) {
      throw new IllegalArgumentException(
          "the catalogue feed carries the same external id more than once: " + repeated);
    }
  }

  private Map<String, Exercise> existingRowsFor(ExerciseSource source, List<CatalogEntry> chunk) {
    return exerciseRepository
        .findByOwnerIdIsNullAndSourceAndExternalIdIn(
            source, chunk.stream().map(CatalogEntry::externalId).toList())
        .stream()
        .collect(toMap(Exercise::getExternalId, identity()));
  }

  private static Exercise newCatalogueRow(ExerciseSource source, String externalId) {
    Exercise row = new Exercise();
    row.setId(UuidV7.generate());
    row.setExternalId(externalId);
    row.setSource(source);
    return row;
  }

  /**
   * Every field the feed carries, copied across whether or not it changed. A field-by-field
   * comparison first would save writes on an import that changed nothing, and cost a comparison on
   * every one of 870 rows to find that out; at this size the write is cheaper than knowing.
   *
   * <p>{@code nameNormalized} is derived through {@link NameNormalizer} and never by hand: search
   * folds a query with the same code, and a value produced any other way matches nothing and
   * reports nothing.
   *
   * <p>The three array columns are {@code NOT NULL}, so an entry that omits one becomes an empty
   * list rather than a failed insert; {@code instructions} is nullable. Null members are dropped
   * from all four lists, as REST writes refuse them. The kind is re-derived on every import, so a
   * user never edits a catalogue row's kind (BR-05) and a feed category change is followed.
   */
  private static void apply(CatalogEntry entry, Exercise row) {
    row.setName(entry.name());
    row.setNameNormalized(NameNormalizer.normalize(entry.name()));
    row.setForce(entry.force());
    row.setLevel(entry.level());
    row.setMechanic(entry.mechanic());
    row.setEquipment(entry.equipment());
    row.setCategory(entry.category());
    row.setDefaultKind(entry.kind());
    row.setPrimaryMuscles(orEmpty(entry.primaryMuscles()));
    row.setSecondaryMuscles(orEmpty(entry.secondaryMuscles()));
    row.setInstructions(entry.instructions() == null ? null : orEmpty(entry.instructions()));
    row.setImagePaths(orEmpty(entry.imagePaths()));
    row.setLicenseCode(entry.licenseCode());
    row.setLicenseAuthor(entry.licenseAuthor());
    row.setSourceUrl(entry.sourceUrl());
    row.setDeletedAt(null);
  }

  private static void warnOnExistingCollision(
      ExerciseSource source, CatalogEntry entry, boolean collides) {
    if (collides) {
      LOG.warn(
          "Catalogue {} row {} now shares its name with another catalogue; kept for curation",
          source,
          entry.externalId());
    }
  }

  private static void requireCatalogueSource(ExerciseSource source) {
    if (source == null || source == ExerciseSource.USER) {
      throw new IllegalArgumentException(source + " is not a catalogue feed");
    }
  }

  private static List<String> orEmpty(List<String> values) {
    return values == null ? List.of() : values.stream().filter(Objects::nonNull).toList();
  }
}
