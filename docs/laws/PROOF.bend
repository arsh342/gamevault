# PROOF.bend — proofs of every law in LAWS.bend. Gate: `bend PROOF.bend`
# must print ALL PROOFS CHECK. AI-owned: proofs may change, laws may not.

import Base
import ./LAWS.bend as Laws

def Laws.chess_captures_ignore_blocked_ahead(fwd, diag):
  match diag:
    case True{}:
      {==}
    case False{}:
      {==}

def Laws.ludo_home_column_first_step_legal():
  {==}

def Laws.ludo_home_column_exact_finish_legal():
  {==}

def Laws.ludo_home_column_overshoot_illegal():
  {==}

def Laws.ludo_two_player_second_start_is_27():
  {==}

def Laws.seat_count_solo_wordhunch_is_one():
  {==}

def Laws.lock_resets_capped_at_15():
  {==}

def Laws.lock_resets_below_cap_pass_through():
  {==}

def Laws.seat_count_two_seat_games_is_two():
  {==}

def Laws.seat_count_ludo_catalog_is_four():
  {==}

def Laws.seat_count_memory_catalog_labels_are_two():
  {==}

def Laws.solo_seat_zero_is_in_range():
  {==}

def Laws.solo_seat_one_is_out_of_range():
  {==}

def Laws.two_seat_second_seat_is_in_range():
  {==}

def Laws.two_seat_seat_two_is_out_of_range():
  {==}

def Laws.ludo_fourth_seat_is_in_range():
  {==}

def Laws.ludo_seat_four_is_out_of_range():
  {==}

def Laws.two_seat_draw_class_allows_ongoing():
  {==}

def Laws.two_seat_draw_class_allows_won():
  {==}

def Laws.two_seat_draw_class_forbids_lost():
  {==}

def Laws.two_seat_draw_class_allows_draw():
  {==}

def Laws.two_seat_draw_class_forbids_unknown_tag():
  {==}

def Laws.multi_seat_no_draw_class_allows_ongoing():
  {==}

def Laws.multi_seat_no_draw_class_allows_won():
  {==}

def Laws.multi_seat_no_draw_class_forbids_lost():
  {==}

def Laws.multi_seat_no_draw_class_forbids_draw():
  {==}

def Laws.solo_won_lost_class_allows_ongoing():
  {==}

def Laws.solo_won_lost_class_allows_won():
  {==}

def Laws.solo_won_lost_class_allows_lost():
  {==}

def Laws.solo_won_lost_class_forbids_draw():
  {==}

def Laws.solo_won_only_class_allows_ongoing():
  {==}

def Laws.solo_won_only_class_allows_won():
  {==}

def Laws.solo_won_only_class_forbids_lost():
  {==}

def Laws.solo_won_only_class_forbids_draw():
  {==}

def Laws.solo_lost_only_class_allows_ongoing():
  {==}

def Laws.solo_lost_only_class_forbids_won():
  {==}

def Laws.solo_lost_only_class_allows_lost():
  {==}

def Laws.solo_lost_only_class_forbids_draw():
  {==}

def Laws.blackjack_allows_ongoing():
  {==}

def Laws.blackjack_allows_won():
  {==}

def Laws.blackjack_allows_lost():
  {==}

def Laws.blackjack_allows_draw_push():
  {==}

def Laws.blackjack_forbids_unknown_tag():
  {==}

def Laws.arcade_running_game_is_ongoing_tag():
  {==}

def Laws.arcade_finished_won_game_is_won_tag():
  {==}

def Laws.arcade_finished_unwon_game_is_lost_tag():
  {==}

def Laws.terminal_game_rejects_every_move(listed):
  match listed:
    case True{}:
      {==}
    case False{}:
      {==}

def Laws.ongoing_game_accepts_exactly_listed_moves(listed):
  match listed:
    case True{}:
      {==}
    case False{}:
      {==}

def Laws.terminal_game_shows_no_legal_moves(count):
  match count:
    case 0n:
      {==}
    case 1n+p:
      {==}

def Laws.ongoing_game_shows_listed_move_count(count):
  match count:
    case 0n:
      {==}
    case 1n+p:
      {==}

def Laws.deterministic_replay_same_inputs_same_result(state, moves):
  {==}

def Laws.replay_empty_log_keeps_initial_state(state):
  {==}

def Laws.replay_log_accumulates_each_step():
  {==}

def Laws.playout_steps_capped_at_500():
  {==}

def Laws.playout_steps_below_cap_pass_through():
  {==}
