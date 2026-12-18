package com.company.sdp.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;
import java.util.List;

@Service
public class JwtService {

    private final Key key;
    private final long expireMillis;

    public JwtService(@Value("${sdp.jwt.secret}") String secret,
                      @Value("${sdp.jwt.expire-minutes:120}") long expireMinutes) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expireMillis = expireMinutes * 60_000L;
    }

    public String issue(UserPrincipal principal) {
        return Jwts.builder()
                .setSubject(principal.getUserId())
                .claim("username", principal.getUsername())
                .claim("name", principal.getRealName())
                .claim("roles", principal.getRoles().stream().toList())
                .claim("perms", principal.getPermissions().stream().toList())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + expireMillis))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    @SuppressWarnings("unchecked")
    public UserPrincipal parse(String token) {
        Claims claims = Jwts.parserBuilder().setSigningKey(key).build()
                .parseClaimsJws(token).getBody();
        List<String> roles = claims.get("roles", List.class);
        List<String> perms = claims.get("perms", List.class);
        return new UserPrincipal(
                claims.getSubject(),
                claims.get("username", String.class),
                claims.get("name", String.class),
                roles == null ? java.util.Set.of() : new java.util.LinkedHashSet<>(roles),
                perms == null ? java.util.Set.of() : new java.util.LinkedHashSet<>(perms));
    }

    public long getExpireMillis() {
        return expireMillis;
    }
}
