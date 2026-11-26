package com.rsdp.officeproduct.importer.office.controller;

import com.rsdp.officeproduct.importer.common.Result;
import com.rsdp.officeproduct.importer.office.dto.*;
import com.rsdp.officeproduct.importer.office.service.OfficeMeetingWizardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/office/floors/{floorId}/spaces/{zoneId}/meeting-wizard")
@RequiredArgsConstructor
public class OfficeMeetingWizardController {
    private final OfficeMeetingWizardService wizardService;
    private final com.rsdp.officeproduct.importer.office.service.OfficeMeetingWizardGuidedService guidedService;

    @PostMapping
    public Result<MeetingWizardStateDto> createOrResume(@PathVariable String floorId,
                                                         @PathVariable String zoneId,
                                                         @RequestBody MeetingWizardCreateRequest request) {
        return Result.ok(wizardService.createOrResume(floorId, zoneId, request));
    }

    @GetMapping
    public Result<MeetingWizardStateDto> get(@PathVariable String floorId, @PathVariable String zoneId,
                                             @RequestParam(required = false) String nodeId) {
        return Result.ok(wizardService.get(floorId, zoneId, nodeId));
    }

    @PutMapping("/answers/{nodeId}")
    public Result<MeetingWizardStateDto> saveAnswer(@PathVariable String floorId,
                                                     @PathVariable String zoneId,
                                                     @PathVariable String nodeId,
                                                     @RequestBody MeetingWizardAnswerRequest request) {
        return Result.ok(wizardService.saveAnswer(floorId, zoneId, nodeId, request));
    }

    @PutMapping("/review")
    public Result<MeetingWizardStateDto> saveReview(@PathVariable String floorId,
                                                     @PathVariable String zoneId,
                                                     @RequestBody MeetingWizardReviewRequest request) {
        return Result.ok(wizardService.saveReview(floorId, zoneId, request));
    }

    @PostMapping("/layout/candidates")
    public Result<MeetingWizardLayoutCandidatesResultDto> layoutCandidates(@PathVariable String floorId, @PathVariable String zoneId,
        @RequestBody MeetingWizardLayoutRequest request) { return Result.ok(guidedService.generate(floorId, zoneId, request)); }

    @GetMapping("/layout/candidates")
    public Result<MeetingWizardLayoutCandidatesResultDto> getLayoutCandidates(@PathVariable String floorId, @PathVariable String zoneId) {
        return Result.ok(guidedService.candidates(floorId, zoneId));
    }

    @PutMapping("/layout/selection")
    public Result<MeetingWizardGroupsResultDto> selectLayout(@PathVariable String floorId, @PathVariable String zoneId,
        @RequestBody MeetingWizardLayoutSelectionRequest request) { return Result.ok(guidedService.selectLayout(floorId, zoneId, request)); }

    @GetMapping("/groups")
    public Result<MeetingWizardGroupsResultDto> draftGroups(@PathVariable String floorId, @PathVariable String zoneId) {
        return Result.ok(guidedService.groups(floorId, zoneId));
    }

    @PostMapping("/groups/{groupId}/candidates")
    public Result<MeetingWizardProductCandidatesResultDto> productCandidates(@PathVariable String floorId, @PathVariable String zoneId,
        @PathVariable String groupId, @RequestBody MeetingWizardCandidateRequest request) {
        return Result.ok(guidedService.productCandidates(floorId, zoneId, groupId, request));
    }

    @PutMapping("/groups/{groupId}/selection")
    public Result<MeetingWizardGroupsResultDto> selectProduct(@PathVariable String floorId, @PathVariable String zoneId,
        @PathVariable String groupId, @RequestBody MeetingWizardProductSelectionRequest request) {
        return Result.ok(guidedService.selectProduct(floorId, zoneId, groupId, request));
    }

    @DeleteMapping("/groups/{groupId}/selection")
    public Result<MeetingWizardGroupsResultDto> clearProduct(@PathVariable String floorId, @PathVariable String zoneId,
        @PathVariable String groupId, @RequestBody MeetingWizardWizardRevisionRequest request) {
        return Result.ok(guidedService.clearProduct(floorId, zoneId, groupId, request));
    }

    @PostMapping("/validation")
    public Result<MeetingWizardValidationResultDto> validate(@PathVariable String floorId, @PathVariable String zoneId,
        @RequestBody MeetingWizardWizardRevisionRequest request) { return Result.ok(guidedService.validate(floorId, zoneId, request)); }

    @PostMapping("/confirm")
    public Result<MeetingWizardValidationResultDto> confirm(@PathVariable String floorId, @PathVariable String zoneId,
        @RequestBody MeetingWizardWizardRevisionRequest request) { return Result.ok(guidedService.confirm(floorId, zoneId, request)); }
}

