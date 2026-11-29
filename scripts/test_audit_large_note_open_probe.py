import unittest,sqlite3,xml.etree.ElementTree as ET
import audit_large_note_open_probe as p

class DiagnosticGuards(unittest.TestCase):
    def crash(self,pid='123',error='android.database.sqlite.SQLiteBlobTooBigException: Row too big to fit into CursorWindow'):
        return f'FATAL EXCEPTION: main\nProcess: com.notessync.app, PID: {pid}\n{error}\n at android.database.sqlite.SQLiteCursor.fillWindow\n at android.database.sqlite.SQLiteConnection.nativeBinding'
    def test_exact_cursor_crash_is_typed(self):
        self.assertEqual({'process':p.ui.PACKAGE,'pid':'123','kind':'SQLiteBlobTooBigException','cursor_row_overflow':True},p.exact_crash(self.crash()))
    def test_empty_logcat_header_is_not_crash(self):
        self.assertIsNone(p.exact_crash('--------- beginning of crash\n'))
    def test_arbitrary_app_crash_is_not_cursor_proof(self):
        with self.assertRaises(AssertionError):p.exact_crash(self.crash(error='java.lang.IllegalStateException: other failure'))
    def test_foreign_process_or_two_crashes_rejected(self):
        with self.assertRaises(AssertionError):p.exact_crash(self.crash().replace(p.ui.PACKAGE,'other.package'))
        with self.assertRaises(AssertionError):p.exact_crash(self.crash()+self.crash('456'))
    def test_matching_title_on_foreign_root_not_editor_success(self):
        r=ET.fromstring('<hierarchy nonce="'+'a'*32+'" root-package="other.package"><node text="Audit small note" bounds="[0,0][100,100]"/></hierarchy>')
        self.assertFalse(p.visible_title(r,'Audit small note'))
    def test_stale_or_missing_nonce_fatal(self):
        with self.assertRaises(AssertionError):p.visible_title(ET.fromstring('<hierarchy root-package="com.notessync.app"/>'),'x')
    def test_whole_note_digest_preserves_unicode_and_metadata(self):
        c=sqlite3.connect(':memory:');c.execute('CREATE TABLE notes(id INTEGER,syncId TEXT,content TEXT,createdAt INTEGER,updatedAt INTEGER)')
        c.execute('INSERT INTO notes VALUES(1,?,?,1,2)',('uuid','Кириллица 😀\u200b'))
        first=p.note_digest(c);self.assertEqual(len('Кириллица 😀\u200b'.encode()),first['rows'][0]['body_bytes'])
        c.execute('UPDATE notes SET updatedAt=3');second=p.note_digest(c)
        self.assertNotEqual(first['whole_notes_sha256'],second['whole_notes_sha256']);self.assertEqual(first['rows'][0]['body_sha256'],second['rows'][0]['body_sha256'])
        c.execute('UPDATE notes SET content=?',('Кириллица 😀\n',));self.assertNotEqual(second['rows'][0]['body_sha256'],p.note_digest(c)['rows'][0]['body_sha256'])
        c.close()

if __name__=='__main__':unittest.main()
