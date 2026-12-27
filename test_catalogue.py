import json
from pathlib import Path
import unittest
from catalogue import inspect, quote


class Economy(unittest.TestCase):
    def setUp(self):
        self.data = json.loads((Path(__file__).parent / "examples/catalogue.json").read_text())
        self.stone = self.data["entries"][0]

    def test_reference(self):
        self.assertEqual(inspect(self.data)["offers"], 1820)
        self.assertEqual(inspect(self.data)["enabled"], 1644)

    def test_round_on_total(self):
        self.assertEqual(quote(self.stone, 1)["buy"], 5)
        self.assertEqual(quote(self.stone, 1)["sell"], 2)
        self.assertEqual(quote(self.stone, 64)["sell"], 156)
        self.assertEqual(quote(self.stone, 65)["buy"], 317)

    def test_disabled(self):
        with self.assertRaises(ValueError):
            quote(dict(self.stone, enabled=False), 1)

    def test_duplicate_id(self):
        self.data["entries"].append(self.stone)
        with self.assertRaises(ValueError):
            inspect(self.data)

    def test_bad_price(self):
        for price in [1.2, True, -1, 0, 2**31]:
            self.stone["buyXp"] = price
            with self.assertRaises(ValueError):
                inspect(self.data)
