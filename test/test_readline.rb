require 'readline'

puts "JRuby Readline test started."

begin
  Readline.completion_proc = proc { |s| %w[foo bar baz].grep(/^#{Regexp.escape(s)}/) }
  puts "Readline module loaded and basic method called successfully."
rescue LoadError => e
  puts "Error: Could not load 'readline' gem. #{e.message}"
  exit 1
rescue NoMethodError => e
  puts "Error: Readline method not found or failed. #{e.message}"
  exit 1
rescue => e
  puts "An unexpected error occurred: #{e.class}: #{e.message}"
  exit 1
end

puts "JRuby Readline test finished successfully."
