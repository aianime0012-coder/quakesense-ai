import 'package:flutter/material.dart';
import '../models/seismic_models.dart';

class RiskCard extends StatelessWidget {
  final SeismicForecast forecast;
  final int activeCrowdTriggers;

  const RiskCard({
    super.key,
    required this.forecast,
    required this.activeCrowdTriggers,
  });

  Color _levelColor(String level) {
    switch (level) {
      case 'CRITICAL':
        return Colors.red.shade700;
      case 'HIGH':
        return Colors.deepOrange;
      case 'ELEVATED':
        return Colors.amber.shade700;
      case 'MODERATE':
        return Colors.blue.shade600;
      default:
        return Colors.green.shade700;
    }
  }

  @override
  Widget build(BuildContext context) {
    final color = _levelColor(forecast.alertLevel);
    return Card(
      elevation: 2,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: color.withAlpha((0.4 * 255).round()), width: 1.5),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                  decoration: BoxDecoration(
                    color: color.withAlpha((0.14 * 255).round()),
                    borderRadius: BorderRadius.circular(20),
                  ),
                  child: Text(
                    '${forecast.alertLevel} RISK',
                    style: TextStyle(
                      color: color,
                      fontWeight: FontWeight.bold,
                      letterSpacing: 0.6,
                    ),
                  ),
                ),
                const Spacer(),
                Text(
                  '${forecast.riskScore.toStringAsFixed(1)} / 100',
                  style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                        fontWeight: FontWeight.bold,
                        color: color,
                      ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            LinearProgressIndicator(
              value: (forecast.riskScore / 100.0).clamp(0.0, 1.0),
              minHeight: 8,
              borderRadius: BorderRadius.circular(8),
              color: color,
              backgroundColor: color.withAlpha((0.15 * 255).round()),
            ),
            const SizedBox(height: 12),
            Text(
              forecast.advisory,
              style: Theme.of(context).textTheme.bodyMedium,
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                _MetricChip(
                  label: '24h Aftershock Prob',
                  value:
                      '${(forecast.aftershockProbability24h * 100).toStringAsFixed(1)}%',
                ),
                _MetricChip(
                  label: 'b-value',
                  value: forecast.estimatedBValue.toStringAsFixed(2),
                ),
                _MetricChip(
                  label: '7d Quakes',
                  value: '${forecast.recentEventCount}',
                ),
                _MetricChip(
                  label: 'Phone Triggers',
                  value: '$activeCrowdTriggers',
                ),
              ],
            ),
            const Divider(height: 24),
            Text(
              'Recommended Actions',
              style: Theme.of(context).textTheme.titleSmall?.copyWith(
                    fontWeight: FontWeight.bold,
                  ),
            ),
            const SizedBox(height: 6),
            ...forecast.safetyActions.map(
              (action) => Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Icon(Icons.shield_outlined, size: 16, color: color),
                    const SizedBox(width: 8),
                    Expanded(child: Text(action)),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _MetricChip extends StatelessWidget {
  final String label;
  final String value;

  const _MetricChip({required this.label, required this.value});

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            style: Theme.of(context).textTheme.labelSmall,
          ),
          Text(
            value,
            style: Theme.of(context).textTheme.titleSmall?.copyWith(
                  fontWeight: FontWeight.bold,
                ),
          ),
        ],
      ),
    );
  }
}
