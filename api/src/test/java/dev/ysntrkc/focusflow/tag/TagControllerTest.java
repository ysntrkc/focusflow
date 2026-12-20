package dev.ysntrkc.focusflow.tag;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(TagController.class)
@WithApiSecurity
class TagControllerTest {
  private static final String PATH = "/api/v1/tags";
  @Autowired private MockMvc mvc;
  @MockitoBean private TagService tags;
  @MockitoBean private JwtService jwt;

  @Test
  void should_listTagsAndReturnLocation_when_creatingATag() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var tag = new TagResponse(id, "Yazım", "#3D3A8C", 0);
    given(tags.list(user)).willReturn(List.of(tag));
    given(tags.create(user, new CreateTagRequest(id, tag.name(), tag.color()))).willReturn(tag);

    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("Yazım"));
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                {"id":"%s","name":"Yazım","color":"#3D3A8C"}
                """
                        .formatted(id)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", PATH + "/" + id))
        .andExpect(jsonPath("$.version").value(0));
  }

  @Test
  void should_validateNameAndColor_when_writingTags() throws Exception {
    signIn(jwt);
    var id = UuidV7.generate();

    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                {"id":"%s","name":"%s","color":"#123456"}
                """
                        .formatted(id, "a".repeat(41))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                {"color":"#abcd"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("color"));
  }

  @Test
  void should_rejectUnicodeBlankNames_when_renamingATag() throws Exception {
    signIn(jwt);

    mvc.perform(
            patch(PATH + "/" + UuidV7.generate())
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"name":"\u2003"}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("name"));
  }

  @Test
  void should_enforceIfMatchAndOwnership_when_patchingOrDeletingTags() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var foreign = UuidV7.generate();
    var conflict =
        new ConflictException("The resource version has changed", Map.of("serverVersion", 2));
    var notFound = new ResourceNotFoundException("No such tag");
    given(tags.update(eq(user), eq(id), eq("1"), any())).willThrow(conflict);
    given(tags.update(eq(user), eq(foreign), eq("2"), any())).willThrow(notFound);
    given(tags.update(user, id, "2", new UpdateTagRequest("Deney", null)))
        .willReturn(new TagResponse(id, "Deney", "#3D3A8C", 3));
    willThrow(conflict).given(tags).delete(user, id, "1");
    willThrow(notFound).given(tags).delete(user, foreign, "2");

    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                {"name":"Deney"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(3));
    mvc.perform(
            patch(PATH + "/" + foreign)
                .header("Authorization", BEARER)
                .header("If-Match", "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNotFound());

    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER))
        .andExpect(status().isBadRequest());
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER).header("If-Match", "1"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
    mvc.perform(
            delete(PATH + "/" + foreign).header("Authorization", BEARER).header("If-Match", "2"))
        .andExpect(status().isNotFound());
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER).header("If-Match", "3"))
        .andExpect(status().isNoContent());
  }
}
