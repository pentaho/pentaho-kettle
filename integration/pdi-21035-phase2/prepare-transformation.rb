require 'rexml/document'

if ARGV.length != 8
  warn 'Usage: ruby prepare-transformation.rb NAME CONN_A OBJECT_A RESULT_A CONN_B OBJECT_B RESULT_B ENDPOINT_B'
  exit 2
end

name, connection_a, object_a, result_a, connection_b, object_b, result_b, endpoint_b = ARGV
if ARGV.any?(&:empty?) || !name.match?(/\A[A-Za-z][A-Za-z0-9_]*\z/)
  warn 'Provide a simple transformation name and nonempty parameter values.'
  exit 2
end

values = {
  'PDI_POC_CONNECTION_A' => connection_a,
  'PDI_POC_OBJECT_A' => object_a,
  'PDI_POC_RESULT_A' => result_a,
  'PDI_POC_CONNECTION_B' => connection_b,
  'PDI_POC_OBJECT_B' => object_b,
  'PDI_POC_RESULT_B' => result_b,
  'PDI_POC_ENDPOINT_B' => endpoint_b
}
document = REXML::Document.new(File.read(File.join(__dir__, 'mixed-read.ktr')))
document.elements['transformation/info/name'].text = name
document.elements.each('transformation/info/parameters/parameter') do |parameter|
  parameter.elements['default_value'].text = values.fetch(parameter.elements['name'].text)
end
document.write($stdout)