package com.taskflow.customfield.presentation.rest;

import com.taskflow.customfield.application.CustomFieldDefinitionService;
import com.taskflow.customfield.presentation.rest.CustomFieldRequests.CreateCustomFieldRequest;
import com.taskflow.customfield.presentation.rest.CustomFieldRequests.CreateOptionRequest;
import com.taskflow.customfield.presentation.rest.CustomFieldRequests.UpdateCustomFieldRequest;
import com.taskflow.customfield.presentation.rest.CustomFieldRequests.UpdateOptionRequest;
import com.taskflow.customfield.presentation.rest.CustomFieldRequests.VersionRequest;
import com.taskflow.customfield.presentation.rest.CustomFieldResponses.CustomFieldListResponse;
import com.taskflow.customfield.presentation.rest.CustomFieldResponses.CustomFieldResponse;
import com.taskflow.customfield.presentation.rest.CustomFieldResponses.OptionResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사용자 정의 필드 정의·옵션 (계약 {@code listCustomFields}·{@code createCustomField}·{@code updateCustomField}·
 * {@code archiveCustomField}·{@code restoreCustomField}·{@code createCustomFieldOption}·{@code updateCustomFieldOption}·
 * {@code archiveCustomFieldOption}). 목록은 프로젝트를 읽을 수 있으면 누구나, 쓰기는 유효 MANAGER(D-013). 경로에 프로젝트가 없는
 * 오퍼레이션({@code /custom-fields/{id}}·{@code /custom-field-options/{id}})은 엔터티의 프로젝트로 판정한다(읽을 수 없으면 404).
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2).
 */
@RestController
@RequestMapping("/api/v1")
public class CustomFieldController {

    private final CustomFieldDefinitionService service;

    public CustomFieldController(CustomFieldDefinitionService service) {
        this.service = service;
    }

    /** 기본은 활성 필드만, {@code includeArchived=true} 면 보관된 필드도. 각 필드의 옵션은 보관된 것도 포함한다. */
    @GetMapping("/projects/{projectId}/custom-fields")
    CustomFieldListResponse listCustomFields(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return new CustomFieldListResponse(service.list(Actors.require(actor).userId(), projectId, includeArchived)
                .stream().map(CustomFieldResponse::from).toList());
    }

    @PostMapping("/projects/{projectId}/custom-fields")
    @ResponseStatus(HttpStatus.CREATED)
    CustomFieldResponse createCustomField(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody CreateCustomFieldRequest body) {
        return CustomFieldResponse.from(service.create(Actors.require(actor).userId(), projectId, body.toDraft()));
    }

    /** 이름·필수·순서·설정 — {@code version} 만 보내면 400(객체 전체 오류), {@code fieldKey}·{@code fieldType} 은 400 UNKNOWN_FIELD. */
    @PatchMapping("/custom-fields/{fieldId}")
    CustomFieldResponse updateCustomField(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fieldId, @Valid @RequestBody UpdateCustomFieldRequest body) {
        if (!body.hasChanges()) {
            throw nothingToChange("At least one of name, required, position, settings is required.");
        }
        return CustomFieldResponse.from(service.update(Actors.require(actor).userId(), fieldId, body.toChange()));
    }

    @PostMapping("/custom-fields/{fieldId}/archive")
    CustomFieldResponse archiveCustomField(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fieldId, @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return CustomFieldResponse.from(service.archive(Actors.require(actor).userId(), fieldId, body.version(),
                RequestOrigins.of(request)));
    }

    @PostMapping("/custom-fields/{fieldId}/restore")
    CustomFieldResponse restoreCustomField(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fieldId, @Valid @RequestBody VersionRequest body) {
        return CustomFieldResponse.from(service.restore(Actors.require(actor).userId(), fieldId, body.version()));
    }

    @PostMapping("/custom-fields/{fieldId}/options")
    @ResponseStatus(HttpStatus.CREATED)
    OptionResponse createCustomFieldOption(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fieldId, @Valid @RequestBody CreateOptionRequest body) {
        return OptionResponse.from(service.createOption(Actors.require(actor).userId(), fieldId, body.toDraft()));
    }

    /** 라벨·색·순서 — {@code version} 만 보내면 400. */
    @PatchMapping("/custom-field-options/{optionId}")
    OptionResponse updateCustomFieldOption(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID optionId, @Valid @RequestBody UpdateOptionRequest body) {
        if (!body.hasChanges()) {
            throw nothingToChange("At least one of label, color, position is required.");
        }
        return OptionResponse.from(service.updateOption(Actors.require(actor).userId(), optionId, body.toChange()));
    }

    @PostMapping("/custom-field-options/{optionId}/archive")
    OptionResponse archiveCustomFieldOption(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID optionId, @Valid @RequestBody VersionRequest body) {
        return OptionResponse.from(service.archiveOption(Actors.require(actor).userId(), optionId, body.version()));
    }

    private static DomainException nothingToChange(String message) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                List.of(new FieldViolation(null, FieldErrorCode.REQUIRED, message)));
    }
}
