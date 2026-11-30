"""Corrective acceptance. Raw archive verifiers additionally recompute XML/DB/OS evidence independently."""
GENERIC='Защищённая запись'
def large(event):
    assert event['small_control_opened'] is True and event['whole_notes_rows_unchanged'] is True
    assert event['large_body_bytes']==2*1024*1024+8192
    assert event['outcome']=='actual_editor_open','Supported large note did not open'
    assert event['no_drawings'] is True and event['actual_keyboard_save_measured'] is False

def quick(cases):
    assert set(cases)=={'empty','public','protected'}
    for event in cases.values():
        assert event['whole_rows_unchanged'] is True and event['existing_public_row_changed'] is False
        assert event['protected_original_row_unchanged'] is True and event['no_input_or_save_tap_in_target'] is True
        assert event['target_input_from_extras_visible'] is False

def peer(cases):
    assert len(cases)==4 and {(c['task'],c['peer']) for c in cases}=={(t,p) for t in [False,True] for p in [False,True]}
    for event in cases:
        assert event['after_favorite']['content']==event['expected_peer_body']
        assert event['after_favorite']['isFavorite']==1 and event['peer_body_preserved'] is True
        assert event['before']['id']==event['after_favorite']['id'] and event['identity']==event['after_favorite']['syncId']
        assert event['freeze_read_only_same_pid'] is True

def posted(event):
    assert event['owner_text_masked_or_cancelled'] is True and event['after_owner_text'] in [None,GENERIC]
    assert event['whole_notes_unchanged'] is True and event['unrelated_book_and_alerts_unchanged'] is True
    assert event['public_protectNotebook_UI_and_actual_PBKDF2_verified'] is True

def capacity(event):
    assert event['whole_notes_and_notebooks_unchanged'] is True
    assert event['no_limit_timeout_permission_or_clock_override'] is True
    assert event['missing_after_recovery_marked_complete'] is False
    assert event['actual_alarm_count']==event['requested_count'] or event['recovery']['pending'] is True
    if event['label']=='small':assert event['requested_count']==event['actual_alarm_count']==10 and event['recovery']['pending'] is False
