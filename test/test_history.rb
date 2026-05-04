require 'readline'
require 'minitest/autorun'

# Tests covering Readline functionality exercised by HBase shell via IRB:
#   - IRB uses Readline::HISTORY (push, pop, shift, each, clear, size, empty?, [])
#   - IRB uses Readline.completion_proc= (via irb/completion)
#   - IRB uses Readline.completion_case_fold

class TestReadlineHistory < Minitest::Test
  def setup
    Readline::HISTORY.clear
  end

  def teardown
    Readline::HISTORY.clear
  end

  def test_push_and_size
    Readline::HISTORY.push("a", "b", "c")
    assert_equal 3, Readline::HISTORY.size
  end

  def test_push_shovel_operator
    Readline::HISTORY << "x"
    assert_equal 1, Readline::HISTORY.size
  end

  def test_to_a
    Readline::HISTORY.push("a", "b", "c")
    assert_equal ["a", "b", "c"], Readline::HISTORY.to_a
  end

  def test_empty_when_cleared
    Readline::HISTORY.push("a")
    Readline::HISTORY.clear
    assert Readline::HISTORY.empty?
  end

  def test_not_empty_after_push
    Readline::HISTORY.push("a")
    refute Readline::HISTORY.empty?
  end

  def test_pop_returns_last_entry
    Readline::HISTORY.push("1", "2", "3")
    assert_equal "3", Readline::HISTORY.pop
    assert_equal 2, Readline::HISTORY.size
    assert_equal "2", Readline::HISTORY.pop
    assert_equal "1", Readline::HISTORY.pop
    assert_equal 0, Readline::HISTORY.size
  end

  def test_pop_empty_returns_nil
    assert_nil Readline::HISTORY.pop
  end

  def test_shift_returns_first_entry
    Readline::HISTORY.push("1", "2", "3")
    assert_equal "1", Readline::HISTORY.shift
    assert_equal 2, Readline::HISTORY.size
    assert_equal "2", Readline::HISTORY.shift
    assert_equal "3", Readline::HISTORY.shift
    assert_equal 0, Readline::HISTORY.size
  end

  def test_shift_empty_returns_nil
    assert_nil Readline::HISTORY.shift
  end

  def test_element_reference
    Readline::HISTORY.push("a", "b", "c")
    assert_equal "a", Readline::HISTORY[0]
    assert_equal "b", Readline::HISTORY[1]
    assert_equal "c", Readline::HISTORY[2]
  end

  def test_element_reference_negative_index
    Readline::HISTORY.push("a", "b", "c")
    assert_equal "c", Readline::HISTORY[-1]
    assert_equal "a", Readline::HISTORY[-3]
  end

  def test_element_set
    Readline::HISTORY.push("a", "b", "c")
    Readline::HISTORY[1] = "updated"
    assert_equal "updated", Readline::HISTORY[1]
  end

  def test_delete_at
    Readline::HISTORY.push("a", "b", "c")
    deleted = Readline::HISTORY.delete_at(1)
    assert_equal "b", deleted
    assert_equal 2, Readline::HISTORY.size
    assert_equal ["a", "c"], Readline::HISTORY.to_a
  end

  def test_delete_at_negative_index
    Readline::HISTORY.push("a", "b", "c")
    deleted = Readline::HISTORY.delete_at(-1)
    assert_equal "c", deleted
    assert_equal ["a", "b"], Readline::HISTORY.to_a
  end

  def test_each
    Readline::HISTORY.push("a", "b", "c")
    result = []
    Readline::HISTORY.each { |e| result << e }
    assert_equal ["a", "b", "c"], result
  end

  def test_enumerable_map
    Readline::HISTORY.push("a", "b")
    assert_equal ["A", "B"], Readline::HISTORY.map(&:upcase)
  end

  def test_length_alias
    Readline::HISTORY.push("a", "b")
    assert_equal 2, Readline::HISTORY.length
  end
end

class TestReadlineCompletion < Minitest::Test
  def test_completion_proc_set_and_get
    pr = proc { |s| ["foo", "bar"].grep(/^#{Regexp.escape(s)}/) }
    Readline.completion_proc = pr
    assert_equal pr, Readline.completion_proc
  end

  def test_completion_proc_requires_callable
    assert_raises(ArgumentError) { Readline.completion_proc = "not callable" }
  end

  def test_completion_case_fold_default
    assert_nil Readline.completion_case_fold
  end

  def test_completion_case_fold_set
    Readline.completion_case_fold = true
    assert_equal true, Readline.completion_case_fold
  ensure
    Readline.completion_case_fold = nil
  end

  def test_completion_append_character_returns_nil
    # JLine 3 does not support this; we return nil rather than raising
    assert_nil Readline.completion_append_character
  end
end
