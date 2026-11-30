package com.jobpilot.modules.company.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCompanyRequest(
        @NotBlank @Size(max = 128) String name,
        @Size(max = 10000) String intro,
        @Size(max = 2000) String business,
        @Size(max = 64) String industry,
        @Pattern(regexp = "^$|SOE|PRIVATE|FOREIGN|JOINT_VENTURE|OTHER", message = "企业性质取值非法")
        String ownershipType,
        List<@Size(max = 32) String> tags) {
}
