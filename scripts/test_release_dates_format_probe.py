"""Actual API28 single-digit-hour regression and strict committed-date comparison guards."""
import unittest
from zoneinfo import ZoneInfo
import datetime
import release_editor_dates_probe as probe

class DateFormatGuards(unittest.TestCase):
    # Actual native46209545057 fixture-input DB and matching dates-failure XML/PNG.
    stamp=1795741787000
    utc=ZoneInfo('UTC')
    def test_actual_localized_single_digit_hour_matches_committed_epoch(self):
        self.assertTrue(probe.matches('27.11.2026, 1:09',self.stamp,self.utc))
    def test_padded_hour_two_digit_year_and_unicode_space_remain_valid(self):
        for text in ['27.11.2026, 01:09','27.11.26 1:09','27.11.26,\u202f01:09']:
            self.assertTrue(probe.matches(text,self.stamp,self.utc),text)
    def test_midnight_and_non_padded_locale_day_month_are_numeric_not_padding_checks(self):
        stamp=int(datetime.datetime(2026,1,5,0,3,tzinfo=self.utc).timestamp()*1000)
        for text in ['5.1.2026, 0:03','05.01.2026, 00:03','5.1.26 0:03']:
            self.assertTrue(probe.matches(text,stamp,self.utc),text)
    def test_wrong_date_hour_minute_or_year_are_never_accepted(self):
        for text in ['28.11.2026, 1:09','27.10.2026, 1:09','27.11.2025, 1:09','27.11.2026, 2:09','27.11.2026, 1:10']:
            self.assertFalse(probe.matches(text,self.stamp,self.utc),text)
    def test_timezone_is_not_discarded(self):
        zone=ZoneInfo('Europe/Moscow')
        self.assertFalse(probe.matches('27.11.2026, 1:09',self.stamp,zone))
        self.assertTrue(probe.matches('27.11.2026, 4:09',self.stamp,zone))
    def test_malformed_and_extra_text_are_rejected(self):
        for text in ['27/11/2026 1:09','27.11.2026 1:9','27.11.2026 1:09:47','Saved 27.11.2026 1:09','27.11.2026 1:09 Saved','27.11.026 1:09']:
            self.assertFalse(probe.matches(text,self.stamp,self.utc),text)

if __name__=='__main__':unittest.main()
