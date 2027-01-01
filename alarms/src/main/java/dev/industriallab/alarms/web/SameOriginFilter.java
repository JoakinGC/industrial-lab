package dev.industriallab.alarms.web;

import dev.industriallab.alarms.config.AlarmsProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.List;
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
 * There are no users nor passwords, so any page open in the browser of an operator could try to
 * call this API. Two checks keep them away, besides that actions only take JSON:
 *
 * <ul>
 *   <li>The host has to be a known one, or a site could reach this machine through a name of its
 *       own ("DNS rebinding") and even read the answers.
 *   <li>What changes something has to come from this same origin, when the browser says from where.
 * </ul>
 */
@Component
class SameOriginFilter extends OncePerRequestFilter {

  private static final Set<String> READ_ONLY = Set.of("GET", "HEAD", "OPTIONS");

  private final Set<String> allowedHosts;
  private final JsonMapper json;

  SameOriginFilter(AlarmsProperties properties, JsonMapper json) {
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
    if (host == null || !allowedHosts.contains(withoutPort(host))) {
      refuse(response, "This host name is not in alarms.allowed-hosts");
    } else if (!READ_ONLY.contains(request.getMethod()) && !isSameOrigin(request, host)) {
      refuse(response, "Requests from other web sites are not accepted");
    } else {
      chain.doFilter(request, response);
    }
  }

  private static String withoutPort(String host) {
    return host.replaceFirst(":\\d*$", "").toLowerCase(Locale.ROOT);
  }

  /** Browsers always send the origin with these methods; other programs do not have one. */
  private static boolean isSameOrigin(HttpServletRequest request, String host) {
    List<String> origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN));
    if (origins.isEmpty()) {
      return true;
    }
    try {
      String authority = URI.create(origins.getFirst()).getRawAuthority();
      return origins.size() == 1 && host.equalsIgnoreCase(authority);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private void refuse(HttpServletResponse response, String detail) throws IOException {
    response.setStatus(HttpStatus.FORBIDDEN.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response
        .getOutputStream()
        .write(
            json.writeValueAsBytes(ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, detail)));
  }
}
