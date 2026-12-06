import 'package:flutter/material.dart';
import 'package:intl/intl.dart';
import '../models/seismic_models.dart';

class QuakeList extends StatelessWidget {
  final List<EarthquakeEvent> events;

  const QuakeList({super.key, required this.events});

  @override
  Widget build(BuildContext context) {
    if (events.isEmpty) {
      return const Card(
        child: Padding(
          padding: EdgeInsets.all(16),
          child: Text('No M1.5+ earthquakes recorded within 300 km in the past 7 days.'),
        ),
      );
    }

    final fmt = DateFormat('MMM d, HH:mm');
    return Column(
      children: events.map((ev) {
        final isStrong = ev.magnitude >= 4.5;
        return Card(
          margin: const EdgeInsets.only(bottom: 8),
          child: ListTile(
            leading: CircleAvatar(
              backgroundColor:
                  isStrong ? Colors.deepOrange : Colors.blueGrey.shade700,
              foregroundColor: Colors.white,
              child: Text(
                ev.magnitude.toStringAsFixed(1),
                style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13),
              ),
            ),
            title: Text(
              ev.place,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
            ),
            subtitle: Text(
              '${ev.distanceKm.toStringAsFixed(0)} km away • Depth ${ev.depthKm.toStringAsFixed(0)} km • '
              'P/S: ${ev.estimatedPWaveSec}s / ${ev.estimatedSWaveSec}s',
            ),
            trailing: Text(
              fmt.format(ev.timeUtc.toLocal()),
              style: Theme.of(context).textTheme.labelSmall,
            ),
          ),
        );
      }).toList(),
    );
  }
}
