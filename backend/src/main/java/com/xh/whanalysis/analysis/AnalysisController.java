package com.xh.whanalysis.analysis;

import com.xh.whanalysis.analysis.dto.OverviewResponse;
import com.xh.whanalysis.common.ApiResponse;
import com.xh.whanalysis.common.BizException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/analysis")
public class AnalysisController {

    private final AnalysisService service;

    public AnalysisController(AnalysisService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    public ApiResponse<OverviewResponse> overview(
        @RequestParam(required = false) String start,
        @RequestParam(required = false) String end,
        @RequestParam(defaultValue = "false") boolean refresh
    ) {
        try {
            return ApiResponse.ok(service.overview(start, end, refresh));
        } catch (IllegalArgumentException e) {
            throw new BizException(e.getMessage());
        }
    }
}
