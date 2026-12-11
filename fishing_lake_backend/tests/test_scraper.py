from pathlib import Path
import struct
import tempfile
import unittest

from app.scrapers.openstreetmap_scraper import (
    _iter_shp_polygons_wkt,
    _iter_shp_polylines_midpoint,
    _line_midpoint,
    _merge_nearby_same_name_segments,
    _parse_lakes,
    _relation_polygon_wkt,
    _way_polygon_wkt,
)
from app.scrapers.wikipedia_enricher import (
    clean_extract,
    is_usable_photo_url,
    is_water_article,
    titles_match,
)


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

    def test_merge_nearby_same_name_segments_collapses_river_but_keeps_distant_lakes(self):
        items = [
            # Three consecutive segments of the same stream (~1 km apart)
            {"name": "Pârâul Lăzarea", "lat": 46.74, "lon": 25.52, "osm_type": "way", "osm_id": 1},
            {"name": "Pârâul Lăzarea", "lat": 46.75, "lon": 25.53, "osm_type": "way", "osm_id": 2},
            {"name": "Pârâul Lăzarea", "lat": 46.76, "lon": 25.54, "osm_type": "way", "osm_id": 3},
            # Two genuinely distinct lakes with the same name (>50 km apart)
            {"name": "Lacul Roșu", "lat": 46.788, "lon": 25.785, "osm_type": "way", "osm_id": 10},
            {"name": "Lacul Roșu", "lat": 45.052, "lon": 29.571, "osm_type": "way", "osm_id": 11},
        ]
        merged = _merge_nearby_same_name_segments(items)
        by_name = {}
        for item in merged:
            by_name.setdefault(item["name"], []).append(item)

        self.assertEqual(len(by_name["Pârâul Lăzarea"]), 1)
        self.assertEqual(len(by_name["Lacul Roșu"]), 2)

    def test_way_and_relation_polygon_wkt_builders(self):
        ring = [
            {"lat": 46.78, "lon": 25.78},
            {"lat": 46.79, "lon": 25.78},
            {"lat": 46.79, "lon": 25.79},
        ]
        way_wkt = _way_polygon_wkt(ring)
        self.assertIsNotNone(way_wkt)
        self.assertTrue(way_wkt.startswith("MULTILINESTRING(("))
        # Ring should be automatically closed
        self.assertIn("25.7800000 46.7800000)", way_wkt)

        members = [
            {"type": "way", "role": "outer", "geometry": ring + [ring[0]]},
            {
                "type": "way",
                "role": "inner",
                "geometry": [
                    {"lat": 46.784, "lon": 25.784},
                    {"lat": 46.786, "lon": 25.784},
                    {"lat": 46.786, "lon": 25.786},
                    {"lat": 46.784, "lon": 25.784},
                ],
            },
            {"type": "node", "role": "label", "lat": 46.785, "lon": 25.785},
        ]
        rel_wkt = _relation_polygon_wkt(members)
        self.assertIsNotNone(rel_wkt)
        self.assertEqual(rel_wkt.count("("), 3)  # outer wrapper + 2 rings

    def test_parse_lakes_builds_polygon_wkt_without_overpass_center(self):
        elements = [
            {
                "type": "way",
                "id": 53045907,
                "tags": {"natural": "water", "name": "Lacul Roșu"},
                "geometry": [
                    {"lat": 46.785, "lon": 25.785},
                    {"lat": 46.792, "lon": 25.786},
                    {"lat": 46.792, "lon": 25.789},
                    {"lat": 46.785, "lon": 25.785},
                ],
            }
        ]
        parsed = _parse_lakes(elements)
        self.assertEqual(len(parsed), 1)
        self.assertEqual(parsed[0]["name"], "Lacul Roșu")
        self.assertIsNotNone(parsed[0]["boundary_wkt"])

    def test_merge_prefers_polygon_item_over_line_segment(self):
        items = [
            {
                "name": "Dâmbovița",
                "lat": 44.45,
                "lon": 26.03,
                "osm_type": "way",
                "osm_id": 1,
                "boundary_wkt": None,
            },
            {
                "name": "Dâmbovița",
                "lat": 44.455,
                "lon": 26.035,
                "osm_type": "way",
                "osm_id": 2,
                "boundary_wkt": "MULTILINESTRING((26.03 44.45, 26.04 44.45, 26.04 44.46, 26.03 44.45))",
            },
        ]
        merged = _merge_nearby_same_name_segments(items)
        self.assertEqual(len(merged), 1)
        self.assertEqual(merged[0]["osm_id"], 2)

    def test_shapefile_polygon_and_polyline_readers(self):
        with tempfile.TemporaryDirectory() as tmp:
            poly_path = Path(tmp) / "poly.shp"
            pts = [(25.78, 46.78), (25.79, 46.78), (25.79, 46.79), (25.78, 46.78)]
            body = (
                struct.pack("<I4dII", 5, 25.78, 46.78, 25.79, 46.79, 1, len(pts))
                + struct.pack("<I", 0)
                + b"".join(struct.pack("<dd", x, y) for x, y in pts)
            )
            header = b"\x00" * 100
            rec_hdr = struct.pack(">II", 1, len(body) // 2)
            poly_path.write_bytes(header + rec_hdr + body)

            wkts = list(_iter_shp_polygons_wkt(poly_path))
            self.assertEqual(len(wkts), 1)
            self.assertTrue(wkts[0].startswith("MULTILINESTRING(("))

            line_path = Path(tmp) / "line.shp"
            line_pts = [(25.0, 46.0), (26.0, 46.0)]
            line_body = (
                struct.pack("<I4dII", 3, 25.0, 46.0, 26.0, 46.0, 1, len(line_pts))
                + struct.pack("<I", 0)
                + b"".join(struct.pack("<dd", x, y) for x, y in line_pts)
            )
            line_path.write_bytes(header + struct.pack(">II", 1, len(line_body) // 2) + line_body)

            mids = list(_iter_shp_polylines_midpoint(line_path))
            self.assertEqual(len(mids), 1)
            self.assertAlmostEqual(mids[0][0], 46.0, places=5)
            self.assertAlmostEqual(mids[0][1], 25.5, places=5)


class TestWikipediaEnricher(unittest.TestCase):
    def test_titles_match_ignores_accents_and_generic_prefixes(self):
        self.assertTrue(titles_match("Lacul Sfânta Ana", "Lacul Sfânta Ana"))
        self.assertTrue(titles_match("Olt", "Râul Olt"))
        self.assertTrue(titles_match("Lacul Roșu", "Lacul Roșu (România)"))
        self.assertFalse(titles_match("Lacul Sfânta Ana", "Băile Tușnad"))

    def test_water_article_and_photo_filters(self):
        self.assertTrue(is_water_article("Szent Anna-tó", "A Szent Anna-tó Erdély egyetlen krátertója."))
        self.assertFalse(is_water_article("Kolozsvár", "Kolozsvár város Erdélyben."))
        self.assertTrue(is_usable_photo_url("https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/Lake.jpg/800px-Lake.jpg"))
        self.assertFalse(is_usable_photo_url("https://upload.wikimedia.org/wikipedia/commons/Flag_of_Romania.svg"))

    def test_clean_extract_truncates_gracefully(self):
        long_text = "word " * 120
        cleaned = clean_extract(long_text, max_chars=80)
        self.assertTrue(cleaned.endswith("…"))
        self.assertLessEqual(len(cleaned), 80)


if __name__ == "__main__":
    unittest.main()
