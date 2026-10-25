package com.taskflow.contract;

import java.util.Set;
import java.util.TreeSet;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 실제 MVC 매핑 중 /api/v1 아래의 엔드포인트를 {@link OpenApiContract} 와 같은 형태로 모은다. */
final class ImplementedEndpoints {

    private ImplementedEndpoints() {
    }

    /** 메서드를 지정하지 않은 매핑은 {@code "ANY ..."} 로 남긴다 — 계약에 그런 오퍼레이션은 없으므로 위반으로 드러난다. */
    static Set<String> of(RequestMappingHandlerMapping handlerMapping) {
        Set<String> endpoints = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (!pattern.equals(OpenApiContract.API_PREFIX) && !pattern.startsWith(OpenApiContract.API_PREFIX + "/")) {
                    continue;
                }
                String path = OpenApiContract.normalize(pattern);
                if (methods.isEmpty()) {
                    endpoints.add("ANY " + path);
                }
                for (RequestMethod method : methods) {
                    endpoints.add(method.name() + " " + path);
                }
            }
        }
        return endpoints;
    }
}
