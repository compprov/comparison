| Variant | Capture ms / 1k it. (median) | Capture + persist ms / 1k it. (median) | Overhead vs native (median, min-max) | Artifact KB / 1k it. | Records / it. |
|---|---|---|---|---|---|
| native | 0,58 | 0,58 | 1.00x | - | - |
| compprov | 6,07 | 38,18 | 65,13x (14,07-77,87) | 6352 | 14,0 |
| compprov-min | 5,36 | 31,26 | 52,57x (12,27-66,08) | 3982 | 14,0 |
| compprov-gzip | 5,43 | 56,03 | 99,80x (22,26-283,64) | 265 | 14,0 |
| compprov-folded | 3,03 | 15,18 | 25,48x (6,69-146,42) | 2565 | 6,0 |
| compprov-folded-min | 3,05 | 12,43 | 20,84x (4,96-104,08) | 1609 | 6,0 |
| compprov-folded-gzip | 3,08 | 21,20 | 35,89x (8,76-128,48) | 93 | 6,0 |
| manual-log | 12,72 | 12,72 | 21,20x (5,61-82,76) | 2132 | 14,0 |
| w3c-prov | 7,24 | 59,63 | 102,43x (20,63-143,31) | 5730 | 14,0 |
| opentelemetry | 4,77 | 9,84 | 16,57x (4,69-21,61) | 2370 | 8,0 |
