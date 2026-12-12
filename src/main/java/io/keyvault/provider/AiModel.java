package io.keyvault.provider;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "models")
@Getter
@Setter
@NoArgsConstructor
public class AiModel {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "display_name", nullable = false, length = 160)
    private String displayName;

    @Column(name = "input_cost_per_1k", nullable = false, precision = 14, scale = 6)
    private BigDecimal inputCostPer1k = BigDecimal.ZERO;

    @Column(name = "output_cost_per_1k", nullable = false, precision = 14, scale = 6)
    private BigDecimal outputCostPer1k = BigDecimal.ZERO;

    @Column(name = "context_window")
    private Integer contextWindow;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
