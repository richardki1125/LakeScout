import unittest

from app.scrapers.openstreetmap_scraper import _line_midpoint, _parse_lakes


class TestOpenStreetMapScraper(unittest.TestCase):
    def test_line_midpoint_interpolates_halfway_point(self):
        geometry = [
            {"lat": 46.0, "lon": 25.0},
            {"lat": 46.0, "lon": 26.0},
        ]
        midpoint = _line_midpoint(geometry)
        self.assertIsNotNone(midpoint)
        self.assertAlmostEqual(midpoint[0], 46.0, places=5)
        self.assertAlmostEqual(midpoint[1], 25.5, places=5)

    def test_parse_lakes_deduplicates_by_osm_identity_and_parses_river(self):
        elements = [
            {
                "type": "node",
                "id": 101,
                "lat": 46.12,
                "lon": 25.88,
                "tags": {"natural": "water", "name": " Szent Anna-tó "},
            },
            {
                "type": "node",
                "id": 101,
                "lat": 46.12,
                "lon": 25.88,
                "tags": {"natural": "water", "name": "Szent Anna-tó"},
            },
            {
                "type": "way",
                "id": 202,
                "tags": {"waterway": "river", "name": "Olt"},
                "geometry": [
                    {"lat": 46.0, "lon": 25.0},
                    {"lat": 46.2, "lon": 25.0},
                ],
            },
            {
                "type": "node",
                "id": 303,
                "lat": 46.5,
                "lon": 25.5,
                "tags": {"natural": "water"},  # missing name -> ignored
            },
        ]

        parsed = _parse_lakes(elements)
        self.assertEqual(len(parsed), 2)
        self.assertEqual(parsed[0]["name"], "Szent Anna-tó")
        self.assertEqual(parsed[1]["name"], "Olt")
        self.assertAlmostEqual(parsed[1]["lat"], 46.1, places=5)


if __name__ == "__main__":
    unittest.main()
