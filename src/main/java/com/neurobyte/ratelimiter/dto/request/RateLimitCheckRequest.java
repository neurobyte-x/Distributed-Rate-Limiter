package com.neurobyte.ratelimiter.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RateLimitCheckRequest {
    @NotBlank
    @Size(max = 2048)
    @Pattern(regexp = "^/[\\p{Alnum}/._~!$&'()*+,;=:@%-]*$", message = "must be an absolute application path")
    private String endpoint;
}
