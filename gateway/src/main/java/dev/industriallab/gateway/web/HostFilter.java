package dev.industriallab.gateway.web;

import dev.industriallab.gateway.config.GatewayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refuses a host name that is not a known one, or another web site could read this API through a
 * name of its own that resolves to this machine ("DNS rebinding"). The API changes nothing, so
 * there is nothing else to check.
 */
@Component
class HostFilter extends OncePerRequestFilter {

  private final Set<String> allowedHosts;
  private final JsonMapper json;

  HostFilter(GatewayProperties properties, JsonMapper json) {
    this.allowedHosts =
        properties.allowedHosts().stream()
            .map(host -> host.toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());
    this.json = json;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String host = request.getHeader(HttpHeaders.HOST);
    if (host != null && allowedHosts.contains(withoutPort(host))) {
      chain.doFilter(request, response);
      return;
    }
    response.setStatus(HttpStatus.FORBIDDEN.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.FORBIDDEN, "This host name is not in gateway.allowed-hosts");
    response.getOutputStream().write(json.writeValueAsBytes(problem));
  }

  private static String withoutPort(String host) {
    return host.replaceFirst(":\\d*$", "").toLowerCase(Locale.ROOT);
  }
}
