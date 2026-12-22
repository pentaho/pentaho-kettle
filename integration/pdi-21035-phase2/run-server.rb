require 'net/http'
require 'openssl'
require 'open3'
require 'rexml/document'
require 'securerandom'
require 'uri'
require 'fileutils'

if ARGV.length < 9 || ARGV.length > 10
  warn 'Usage: ruby run-server.rb SERVER_URL SHARED_LOCAL SERVER_OUTPUT CONN_A OBJECT_A EXPECTED_A CONN_B OBJECT_B EXPECTED_B [rounds]'
  exit 2
end

server_url, shared_local, server_output, connection_a, object_a, expected_a, connection_b, object_b, expected_b, rounds_arg = ARGV
rounds_arg ||= '3'
user = ENV['PDI_POC_SERVER_USER']
password = ENV['PDI_POC_SERVER_PASSWORD']
begin
  uri = URI.parse(server_url)
  valid_uri = %w[http https].include?(uri.scheme) && uri.host && !uri.userinfo && !uri.query && !uri.fragment
rescue URI::InvalidURIError
  valid_uri = false
end
unless valid_uri && Dir.exist?(shared_local) && server_output.start_with?('/') && rounds_arg.match?(/\A[1-9][0-9]*\z/) &&
       [user, password, connection_a, object_a, expected_a, connection_b, object_b, expected_b].all? { |value| value && !value.empty? }
  warn 'Provide a server URL, existing shared directory, absolute server output path, nonempty test values, credentials in PDI_POC_SERVER_USER/PDI_POC_SERVER_PASSWORD, and positive rounds.'
  exit 2
end

File.umask(0o077)
uri.path = uri.path.sub(%r{/*\z}, '') + '/'
base = uri.to_s
run_id = SecureRandom.hex(16)
report = File.join(__dir__, 'results', "server-#{run_id}")
FileUtils.mkdir_p(report)
summary = File.join(report, 'summary.txt')
rounds = rounds_arg.to_i
puts "run_id=#{run_id} rounds=#{rounds}"
File.write(summary, "run_id=#{run_id}\nrounds=#{rounds}\nserver_build=verify independently\n")

def request(base, user, password, method, relative, body = nil, headers = {})
  target = URI.join(base, relative)
  http = Net::HTTP.new(target.host, target.port, nil)
  http.use_ssl = target.scheme == 'https'
  http.verify_mode = OpenSSL::SSL::VERIFY_PEER if http.use_ssl?
  http.open_timeout = 15
  http.read_timeout = 180
  call = { 'GET' => Net::HTTP::Get, 'PUT' => Net::HTTP::Put }.fetch(method).new(target.request_uri)
  call.basic_auth(user, password)
  headers.each { |key, value| call[key] = value }
  call.body = body if body
  http.start { |client| client.request(call) }
end

def parse_xml(body)
  raise 'Unexpected XML declaration' if body.match?(/<!DOCTYPE|<!ENTITY/i)
  REXML::Document.new(body)
end

def text(document, xpath)
  node = REXML::XPath.first(document, xpath)
  node ? node.text.to_s.strip : ''
end

def require_success(response, operation)
  return if response.is_a?(Net::HTTPSuccess)
  raise "#{operation} returned HTTP #{response.code}: #{response.body}"
end

def repository_id(base, user, password, name)
  path = "/public/#{name}.ktr"
  encoded = URI.encode_www_form_component(":public:#{name}.ktr")
  response = request(base, user, password, 'GET', "api/repo/files/#{encoded}/tree?depth=0&showHidden=true", nil, 'Accept' => 'application/xml')
  return nil if %w[204 404].include?(response.code)
  require_success(response, 'Repository lookup')
  document = parse_xml(response.body)
  id = text(document, '/repositoryFileTreeDto/file/id')
  raise "Unexpected repository metadata for #{path}" unless text(document, '/repositoryFileTreeDto/file/path') == path && !id.empty?
  id
end

def run_case(base, user, password, report, label, shared_local, server_output, first, second)
  name = "PDI_POC_#{SecureRandom.hex(16)}"
  local_a = File.join(shared_local, "#{name}_a.txt")
  local_b = File.join(shared_local, "#{name}_b.txt")
  remote_a = File.join(server_output, "#{name}_a")
  remote_b = File.join(server_output, "#{name}_b")
  raise 'Generated output path already exists' if File.exist?(local_a) || File.exist?(local_b)
  xml, errors, status = Open3.capture3('ruby', File.join(__dir__, 'prepare-transformation.rb'), name,
                                      first[0], first[1], remote_a, second[0], second[1], remote_b,
                                      ENV.fetch('PDI_POC_ENDPOINT_B', 'http://127.0.0.1:19000'))
  raise "Could not prepare transformation: #{errors}" unless status.success?
  raise 'Generated repository path already exists' if repository_id(base, user, password, name)
  encoded = URI.encode_www_form_component(":public:#{name}.ktr")
  attempted = false
  submitted = false
  terminal = false
  registration_id = nil
  begin
    attempted = true
    upload = request(base, user, password, 'PUT', "api/repo/files/#{encoded}", xml, 'Content-Type' => 'text/plain')
    require_success(upload, 'Repository upload')
    query = URI.encode_www_form('trans' => "/public/#{name}.ktr", 'rep' => 'Pentaho', 'level' => 'Basic')
    submitted = true
    response = request(base, user, password, 'GET', "kettle/executeTrans/?#{query}")
    File.write(File.join(report, "#{label}-response.xml"), response.body)
    require_success(response, 'Server execution')
    unless response.body.strip.empty?
      reply = parse_xml(response.body)
      if reply.root && reply.root.name == 'webresult' && text(reply, '/webresult/result').upcase != 'OK'
        raise "Server rejected execution: #{response.body}"
      end
    end
    query = URI.encode_www_form('name' => name, 'xml' => 'Y', 'sendResult' => 'Y')
    response = request(base, user, password, 'GET', "kettle/transStatus/?#{query}")
    require_success(response, 'Server status')
    File.write(File.join(report, "#{label}-status.xml"), response.body)
    result = parse_xml(response.body)
    state = text(result, '/transstatus/status_desc')
    id = text(result, '/transstatus/id')
    raise 'Unexpected transformation identity' unless text(result, '/transstatus/transname') == name && !id.empty?
    terminal = %w[finished stopped].include?(state.downcase)
    registration_id = id if terminal
    raise "Unexpected transformation status #{state}" unless terminal && state.casecmp('Finished').zero?
    raise 'Server reported transformation errors' unless text(result, '//result/result').upcase == 'Y' && text(result, '//result/nr_errors') == '0'
    step_errors = REXML::XPath.match(result, '//errors').map { |element| element.text.to_s.strip }
    raise 'Server reported step errors' unless step_errors.all? { |count| count == '0' }
    raise 'Missing or incorrect shared output; check the shared mount and expected contents' unless
      File.file?(local_a) && File.file?(local_b) && File.read(local_a).chomp == first[2] && File.read(local_b).chomp == second[2]
  ensure
    if submitted && !terminal
      warn "Execution may still be active; repository file /public/#{name}.ktr was left in place for inspection."
      File.open(File.join(report, 'summary.txt'), 'a') { |file| file.puts("LEFT /public/#{name}.ktr: execution status unverified") }
    elsif attempted
      begin
        if registration_id
          query = URI.encode_www_form('name' => name, 'id' => registration_id, 'xml' => 'Y')
          removal = request(base, user, password, 'GET', "kettle/removeTrans/?#{query}")
          require_success(removal, 'Transformation cleanup')
          result = parse_xml(removal.body)
          raise 'Transformation cleanup was rejected' unless text(result, '/webresult/result').upcase == 'OK'
        end
        id = repository_id(base, user, password, name)
        if id
          deletion = request(base, user, password, 'PUT', 'api/repo/files/delete', id, 'Content-Type' => 'text/plain')
          require_success(deletion, 'Repository cleanup')
        end
      rescue StandardError => error
        warn "Repository cleanup failed for /public/#{name}.ktr: #{error.message}"
        raise
      end
    end
  end
  puts "PASS #{label}"
  File.open(File.join(report, 'summary.txt'), 'a') { |file| file.puts("PASS #{label}") }
  true
rescue StandardError => error
  warn "FAIL #{label}: #{error.message}"
  File.open(File.join(report, 'summary.txt'), 'a') { |file| file.puts("FAIL #{label}: #{error.message}") }
  false
end

first = [connection_a, object_a, expected_a]
second = [connection_b, object_b, expected_b]
unless run_case(base, user, password, report, 'control-a', shared_local, server_output, first, first) &&
       run_case(base, user, password, report, 'control-b', shared_local, server_output, second, second)
  warn "INCONCLUSIVE: server or single-connection control failed. Reports: #{report}"
  exit 2
end
failures = 0
1.upto(rounds) do |round|
  failures += 1 unless run_case(base, user, password, report, "parallel-#{round}", shared_local, server_output, first, second)
end
puts "Completed #{rounds} rounds; #{failures} failed. Reports: #{report}"
exit(failures.zero? ? 0 : 1)