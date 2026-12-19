package com.softstream.n2f.agent.web;

import com.softstream.n2f.agent.config.AgentProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authentification par cle d'API (en-tete X-API-Key). La cle admin est exigee pour /api/v1/knowledge/** et
 * accepte partout. Les cles ne doivent etre utilisees que de serveur a serveur ou derriere une passerelle :
 * une cle embarquee dans une application mobile peut etre extraite.
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

  private final boolean enabled;
  private final String apiKey;
  private final String adminKey;

  public ApiKeyFilter(AgentProperties props) {
    this.enabled = props.security().isEnabled();
    this.apiKey = props.security().apiKey();
    this.adminKey = props.security().adminApiKey();
    if (enabled && !StringUtils.hasText(apiKey)) {
      throw new IllegalStateException("agent.security.api-key (AGENT_API_KEY) est obligatoire : "
          + "definissez-la, ou AGENT_SECURITY_ENABLED=false en developpement uniquement.");
    }
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !enabled || !request.getRequestURI().startsWith("/api/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String provided = req.getHeader("X-API-Key");
    
    // boolean adminRoute = req.getRequestURI().startsWith("/api/v1/knowledge");
    
    boolean adminRoute =
    req.getRequestURI().startsWith("/api/v1/knowledge") || req.getRequestURI().startsWith("/api/v1/telegram");
    
    
    boolean ok = adminRoute ? same(provided, adminKey) : same(provided, apiKey) || same(provided, adminKey);
    if (!ok) {
      res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      res.setContentType("application/problem+json");
      res.getWriter().write("{\"status\":401,\"detail\":\"Cle d'API absente ou invalide.\"}");
      return;
    }
    chain.doFilter(req, res);
  }

  private static boolean same(String a, String b) {
    if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) {
      return false;
    }
    return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
