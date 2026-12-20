package dev.ysntrkc.focusflow.wordcount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import dev.ysntrkc.focusflow.assistants.AssistantIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;

class WordCountIT extends AssistantIntegrationTest {
  private static final String INGEST_WORDS = "/api/v1/ingest/word-counts";
  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

  @Autowired private Clock clock;

  @Test
  void should_upsertPerUtcMinuteAndIgnoreOlderTimestampInSameMinute_when_ingestingWordCounts()
      throws Exception {
    UUID owner = user();
    UUID other = user();
    String wordsToken = scopedToken(owner, List.of("words:write"));
    UUID project = createProject(owner, "Thesis");
    UUID foreignProject = createProject(other, "Other");

    // Foreign projectId -> 404
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(Map.of("projectId", foreignProject, "words", 500))))
        .andExpect(status().isNotFound());

    // Unknown project name -> 422
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("project", "Unknown", "words", 500))))
        .andExpect(status().isUnprocessableContent());

    Instant t1 = Instant.parse("2026-12-10T10:05:20Z");
    Instant t2 = Instant.parse("2026-12-10T10:05:45Z");
    Instant tOlder = Instant.parse("2026-12-10T10:05:10Z");
    Instant tNextMin = Instant.parse("2026-12-10T10:06:05Z");

    // First write in minute 10:05
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "project",
                            "Thesis",
                            "words",
                            1000,
                            "countedAt",
                            t1.toString(),
                            "source",
                            "texcount"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value(project.toString()))
        .andExpect(jsonPath("$.words").value(1000))
        .andExpect(jsonPath("$.countedAt").value(t1.toString()))
        .andExpect(jsonPath("$.source").value("texcount"));

    // Newer write in same UTC minute replaces it
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "projectId",
                            project,
                            "words",
                            1050,
                            "countedAt",
                            t2.toString(),
                            "source",
                            "texcount"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.words").value(1050))
        .andExpect(jsonPath("$.countedAt").value(t2.toString()));

    // Older timestamp in same UTC minute does NOT replace stored value
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "projectId", project, "words", 900, "countedAt", tOlder.toString()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.words").value(1050))
        .andExpect(jsonPath("$.countedAt").value(t2.toString()));

    // Next UTC minute creates a second row
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "projectId",
                            project,
                            "words",
                            1200,
                            "countedAt",
                            tNextMin.toString()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.words").value(1200));

    Long rowCount =
        jdbc.queryForObject(
            "SELECT count(*) FROM word_counts WHERE project_id = ?", Long.class, project);
    assertThat(rowCount).isEqualTo(2L);
  }

  @Test
  void should_computePeriodChangeWithAndWithoutBaseline_when_listingProjectWordCounts()
      throws Exception {
    UUID owner = user();
    String jwtToken = session(owner);
    String wordsToken = scopedToken(owner, List.of("words:write"));
    UUID project = createProject(owner, "Thesis");

    Instant d1 = Instant.parse("2026-12-10T09:00:00Z");
    Instant d2 = Instant.parse("2026-12-12T09:00:00Z");
    Instant d3 = Instant.parse("2026-12-13T09:00:00Z");
    ingestWordCount(wordsToken, project, 5000, d1);
    ingestWordCount(wordsToken, project, 5400, d2);
    ingestWordCount(wordsToken, project, 6240, d3);

    // Period with NO earlier baseline: measured from first count in period (fromFirst = true)
    mvc.perform(
            get("/api/v1/projects/" + project + "/word-counts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .param("from", "2026-12-10T00:00:00Z")
                .param("to", "2026-12-14T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.points.length()").value(3))
        .andExpect(jsonPath("$.baselineBeforeFrom").isEmpty())
        .andExpect(jsonPath("$.change.latest").value(6240))
        .andExpect(jsonPath("$.change.baseline").value(5000))
        .andExpect(jsonPath("$.change.delta").value(1240))
        .andExpect(jsonPath("$.change.fromFirst").value(true));

    // Period WITH earlier baseline (5000 on Dec 10): delta = 6240 - 5000 = 1240, fromFirst = false
    mvc.perform(
            get("/api/v1/projects/" + project + "/word-counts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .param("from", "2026-12-12T00:00:00Z")
                .param("to", "2026-12-14T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.points.length()").value(2))
        .andExpect(jsonPath("$.baselineBeforeFrom.words").value(5000))
        .andExpect(jsonPath("$.change.latest").value(6240))
        .andExpect(jsonPath("$.change.baseline").value(5000))
        .andExpect(jsonPath("$.change.delta").value(1240))
        .andExpect(jsonPath("$.change.fromFirst").value(false));
  }

  @Test
  void should_exposeMilestoneWordsAndWeekWordCountsAndMarkdown_when_projectHasWordCounts()
      throws Exception {
    UUID owner = user();
    String jwtToken = session(owner);
    String wordsToken = scopedToken(owner, List.of("words:write"));
    UUID project = createProject(owner, "Tez");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

    // Create milestone with targetWords
    UUID milestoneId = UuidV7.generate();
    mvc.perform(
            post("/api/v1/milestones")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "id",
                            milestoneId,
                            "projectId",
                            project,
                            "title",
                            "Taslak teslimi",
                            "dueOn",
                            today.plusDays(14).toString(),
                            "targetWords",
                            15000))))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.targetWords").value(15000))
        .andExpect(jsonPath("$.forecast.words").isEmpty());

    // Ingest baseline before week start and count inside the week
    Instant beforeWeek = monday.minusDays(1).atStartOfDay(ISTANBUL).plusHours(12).toInstant();
    Instant inWeek = monday.atStartOfDay(ISTANBUL).plusHours(10).toInstant();
    ingestWordCount(wordsToken, project, 5000, beforeWeek);
    ingestWordCount(wordsToken, project, 6240, inWeek);

    // Milestone forecast now includes words {latest: 6240, target: 15000}
    mvc.perform(
            get("/api/v1/milestones")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .param("projectId", project.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].targetWords").value(15000))
        .andExpect(jsonPath("$[0].forecast.words.latest").value(6240))
        .andExpect(jsonPath("$[0].forecast.words.target").value(15000));

    // Clearing targetWords removes forecast.words
    mvc.perform(
            patch("/api/v1/milestones/" + milestoneId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .header(HttpHeaders.IF_MATCH, "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetWords\":null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetWords").isEmpty())
        .andExpect(jsonPath("$.forecast.words").isEmpty());

    // Week summary includes wordCounts and Markdown has Yazım line
    var weekResponse =
        json.readTree(
            mvc.perform(
                    get("/api/v1/weeks/" + monday)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wordCounts.length()").value(1))
                .andExpect(jsonPath("$.wordCounts[0].projectId").value(project.toString()))
                .andExpect(jsonPath("$.wordCounts[0].name").value("Tez"))
                .andExpect(jsonPath("$.wordCounts[0].latestWords").value(6240))
                .andExpect(jsonPath("$.wordCounts[0].delta").value(1240))
                .andExpect(jsonPath("$.wordCounts[0].fromFirst").value(false))
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    assertThat(weekResponse.path("markdown").asString())
        .contains("### Yazım")
        .contains("- Tez: +1 240 kelime");
  }

  private void ingestWordCount(String token, UUID projectId, int words, Instant countedAt)
      throws Exception {
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "projectId", projectId,
                            "words", words,
                            "countedAt", countedAt.toString()))))
        .andExpect(status().isOk());
  }

  private UUID createProject(UUID owner, String name) throws Exception {
    UUID id = UuidV7.generate();
    mvc.perform(
            post("/api/v1/projects")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(Map.of("id", id, "name", name, "color", "#3D3A8C"))))
        .andExpect(status().isCreated());
    return id;
  }

  private String scopedToken(UUID owner, List<String> scopes) throws Exception {
    return json.readTree(
            mvc.perform(
                    post(TOKENS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            json.writeValueAsString(
                                Map.of("name", "Script", "expiresInDays", 30, "scopes", scopes))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("token")
        .asString();
  }
}
