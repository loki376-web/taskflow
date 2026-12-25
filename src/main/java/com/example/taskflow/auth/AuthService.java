package com.example.taskflow.auth;

import com.example.taskflow.audit.AuditService;
import com.example.taskflow.common.exception.ConflictException;
import com.example.taskflow.common.exception.ForbiddenException;
import com.example.taskflow.common.exception.UnauthorizedException;
import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.JwtService;
import com.example.taskflow.common.security.Role;
import com.example.taskflow.common.security.SecurityUtils;
import com.example.taskflow.tenant.Tenant;
import com.example.taskflow.tenant.TenantMembership;
import com.example.taskflow.tenant.TenantMembershipRepository;
import com.example.taskflow.tenant.TenantRepository;
import com.example.taskflow.tenant.TenantSummaryResponse;
import com.example.taskflow.tenant.User;
import com.example.taskflow.tenant.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_DASHES = Pattern.compile("(^-+|-+$)");

    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final TenantMembershipRepository membershipRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final AuditService auditService;

    public AuthService(UserRepository userRepository,
                       TenantRepository tenantRepository,
                       TenantMembershipRepository membershipRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       RefreshTokenService refreshTokenService,
                       AuditService auditService) {
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.membershipRepository = membershipRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.auditService = auditService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("EMAIL_ALREADY_EXISTS", "An account with this email already exists");
        }

        String slug = resolveSlug(request.tenantName(), request.tenantSlug());
        if (tenantRepository.existsBySlug(slug)) {
            throw new ConflictException("TENANT_SLUG_EXISTS", "Tenant slug is already taken: " + slug);
        }

        User user = userRepository.save(new User(
                email,
                passwordEncoder.encode(request.password()),
                request.fullName().trim()
        ));

        Tenant tenant = tenantRepository.save(new Tenant(request.tenantName().trim(), slug));
        TenantMembership membership = membershipRepository.save(new TenantMembership(tenant, user, Role.OWNER));

        auditService.record(
                tenant.getId(),
                user.getId(),
                "TENANT_CREATED",
                "TENANT",
                tenant.getId(),
                Map.of("slug", tenant.getSlug(), "ownerEmail", user.getEmail())
        );

        String accessToken = jwtService.generateAccessToken(
                user.getId(), tenant.getId(), user.getEmail(), membership.getRole());
        String refreshToken = refreshTokenService.issueNewFamily(user.getId(), tenant.getId());

        return AuthResponse.bearer(
                accessToken,
                refreshToken,
                jwtService.getAccessExpirationSeconds(),
                tenant.getId(),
                membership.getRole(),
                List.of(TenantSummaryResponse.from(membership))
        );
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email or password");
        }

        List<TenantMembership> memberships = membershipRepository.findAllByUserIdOrderByCreatedAtAsc(user.getId());
        if (memberships.isEmpty()) {
            throw new ForbiddenException("User does not belong to any active tenant");
        }

        TenantMembership activeMembership;
        if (request.tenantId() != null) {
            activeMembership = memberships.stream()
                    .filter(m -> m.getTenant().getId().equals(request.tenantId()))
                    .findFirst()
                    .orElseThrow(() -> new ForbiddenException("User is not a member of the requested tenant"));
        } else {
            activeMembership = memberships.getFirst();
        }

        UUID activeTenantId = activeMembership.getTenant().getId();
        String accessToken = jwtService.generateAccessToken(
                user.getId(), activeTenantId, user.getEmail(), activeMembership.getRole());
        String refreshToken = refreshTokenService.issueNewFamily(user.getId(), activeTenantId);

        List<TenantSummaryResponse> tenantSummaries = memberships.stream()
                .map(TenantSummaryResponse::from)
                .toList();

        return AuthResponse.bearer(
                accessToken,
                refreshToken,
                jwtService.getAccessExpirationSeconds(),
                activeTenantId,
                activeMembership.getRole(),
                tenantSummaries
        );
    }

    @Transactional(readOnly = true)
    public AccessTokenResponse switchTenant(SwitchTenantRequest request) {
        AuthenticatedUser current = SecurityUtils.currentUser();
        TenantMembership membership = membershipRepository
                .findByTenantIdAndUserId(request.tenantId(), current.userId())
                .orElseThrow(() -> new ForbiddenException("You do not belong to the requested tenant"));

        String accessToken = jwtService.generateAccessToken(
                current.userId(),
                request.tenantId(),
                current.email(),
                membership.getRole()
        );

        return AccessTokenResponse.bearer(
                accessToken,
                jwtService.getAccessExpirationSeconds(),
                request.tenantId(),
                membership.getRole()
        );
    }

    @Transactional(readOnly = true)
    public AuthResponse refresh(RefreshTokenRequest request) {
        RefreshTokenService.RotationResult rotated = refreshTokenService.rotate(request.refreshToken());

        TenantMembership activeMembership = membershipRepository
                .findByTenantIdAndUserId(rotated.tenantId(), rotated.userId())
                .orElseThrow(() -> {
                    refreshTokenService.revokeFamilyById(rotated.familyId());
                    return new UnauthorizedException("MEMBERSHIP_REVOKED",
                            "User is no longer a member of the token's tenant");
                });

        List<TenantSummaryResponse> tenants = membershipRepository
                .findAllByUserIdOrderByCreatedAtAsc(rotated.userId()).stream()
                .map(TenantSummaryResponse::from)
                .toList();

        String accessToken = jwtService.generateAccessToken(
                rotated.userId(),
                rotated.tenantId(),
                activeMembership.getUser().getEmail(),
                activeMembership.getRole()
        );

        return AuthResponse.bearer(
                accessToken,
                rotated.newRefreshToken(),
                jwtService.getAccessExpirationSeconds(),
                rotated.tenantId(),
                activeMembership.getRole(),
                tenants
        );
    }

    public void logout(LogoutRequest request) {
        refreshTokenService.revokeFamilyByToken(request.refreshToken());
    }

    private String resolveSlug(String tenantName, String explicitSlug) {
        String source = (explicitSlug != null && !explicitSlug.isBlank()) ? explicitSlug : tenantName;
        String normalized = NON_ALNUM.matcher(source.trim().toLowerCase(Locale.ROOT)).replaceAll("-");
        normalized = EDGE_DASHES.matcher(normalized).replaceAll("");
        if (normalized.isEmpty()) {
            normalized = "tenant-" + UUID.randomUUID().toString().substring(0, 8);
        }
        return normalized.length() > 100 ? normalized.substring(0, 100) : normalized;
    }
}
