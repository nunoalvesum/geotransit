/* GeoTransit · tradução para inglês (EN).
   O texto da interface é escrito em português; com EN ativo, cada texto que aparece no ecrã é
   traduzido aqui (frases exatas, padrões com valores, e partes separadas por « · »).
   Nomes próprios (paragens, rotas, localidades, pontos de interesse) ficam como estão. */
(function () {
  const X = {
    'Usar a sua localização?': 'Use your location?', 'Permite usar a sua localização?': 'Allow us to use your location?', 'O GeoTransit quer usar a localização do seu dispositivo só para esta consulta. Não é guardada nem enviada a mais ninguém.': 'GeoTransit wants to use your device location for this query only. It is not stored or sent to anyone else.', 'Agora não': 'Not now', 'Permitir': 'Allow',
    // dados reais (servidor)
    'Melhor opção: ir a pé': 'Best option: walk', 'Município': 'Municipality', 'CIM Ave': 'Ave IC', 'CIM Cávado': 'Cávado IC',
    'Hoje não há partidas.': 'No departures today.', 'Sem serviço hoje': 'No service today', 'Só ao fim de semana': 'Weekends only', 'Só aos sábados': 'Saturdays only', 'Só aos domingos': 'Sundays only', 'Só em dias úteis': 'Weekdays only', 'Só em dias úteis e sábados': 'Weekdays and Saturdays only', 'Só em dias úteis e domingos': 'Weekdays and Sundays only', 'Sem serviço esta semana': 'No service this week', 'Não circula neste dia': 'Does not run on this day',
    'Ex.: Sé de Braga, Guimarães, Hospital…': 'E.g. Sé de Braga, Guimarães, Hospital…', 'Sugestões': 'Suggestions', 'Sugestões em': 'Suggestions in', 'Fechar o destino': 'Close the destination', 'Tirar a origem': 'Remove the origin', 'Qual a sua origem?': 'Where are you starting from?', 'Selecionar o ponto no mapa': 'Pick the point on the map', 'Usar a minha localização atual': 'Use my current location', '◎ Usar a minha localização como origem': '◎ Use my location as the origin', 'Clique no mapa no sítio de onde parte.': 'Click on the map where you start from.', 'Ver esta linha no mapa': 'Show this route on the map', 'da origem': 'from the origin', 'Melhor opção a partir de': 'Best option from', 'Ver outras rotas que passam no destino': 'See other routes serving the destination', 'Para onde quer ir?': 'Where do you want to go?', 'Sem localização: escolha aqui para onde quer ir.': 'No location: choose here where you want to go.', 'apanhar em': 'board at', 'sair em': 'get off at', '← Voltar ao destino': '← Back to the destination', 'Monumento': 'Monument', 'Cultura': 'Culture', 'Saúde': 'Health', 'Ensino': 'Education', 'Centro da cidade': 'City centre', 'Parque': 'Park', 'Para onde quer ir?': 'Where do you want to go?', 'Ainda não há linhas com horários nesta cidade.': 'There are no routes with timetables in this city yet.', 'Escreva uma paragem, uma cidade ou freguesia (ex.: Guimarães) ou um local (ex.: Hospital de Braga).': 'Type a stop, a town or parish (e.g. Guimarães) or a place (e.g. Hospital de Braga).', 'Centro': 'Centre', 'A sua localização, dada pelo dispositivo.': 'Your location, from the device.',
    'Escreva uma paragem, uma cidade ou freguesia (ex.: Guimarães) ou um local (ex.: Hospital de Braga). Pode procurar em Braga, Barcelos, Famalicão e Guimarães.': 'Type a stop, a town or parish (e.g. Guimarães) or a place (e.g. Hospital de Braga). You can search in Braga, Barcelos, Famalicão and Guimarães.',
    'não indicada no MAP': 'not stated in the MAP', 'expirou': 'expired', 'acaba em ≤ 15 dias': 'ends in ≤ 15 days',
    'A sua posição fica fora do Pentágono Urbano: marque no mapa de onde parte.': 'Your position is outside the Urban Pentagon: mark on the map where you are starting from.',
    'Não foi possível obter a localização: marque no mapa de onde parte.': 'Could not get your location: mark on the map where you are starting from.',
    'A credencial não foi guardada: falta definir a chave de cifra no servidor.': 'The credential was not stored: the encryption key is not set on the server.',
    'O MAP respondeu ao teste.': 'The MAP answered the test.', 'A fonte respondeu ao teste.': 'The source answered the test.',
    'O MAP respondeu, mas não tem conjuntos de dados publicados por esta autoridade.': 'The MAP answered, but it has no datasets published by this authority.',
    'A gestão de fontes só está aberta a partir do computador do servidor (falta a autenticação do gestor).': 'Source management is only open from the server computer (manager authentication is still missing).',
    'O servidor não respondeu.': 'The server did not respond.',
    'CIM do Ave': 'Ave Intermunicipal Community', 'CIM do Cávado': 'Cávado Intermunicipal Community',
    // cabeçalho e mapa
    'Pentágono Urbano': 'Urban Pentagon', 'Mapa': 'Map', 'Fontes de dados': 'Data sources', 'Fornecimentos': 'Supplies', 'Ajuda': 'Help',
    'Dados fictícios': 'Fictitious data', 'Esquema 45°': '45° diagram', 'Geográfico': 'Geographic',
    'Toda a região': 'Whole region', 'Escolha uma região na lista ao lado': 'Choose a region from the list on the side', 'Escolha uma região no pentágono ou na lista ao lado →': 'Choose a region on the pentagon or in the list on the side →',
    '© contribuidores do OpenStreetMap': '© OpenStreetMap contributors', 'Dados FICTÍCIOS de demonstração': 'FICTITIOUS demo data',
    '(última versão válida: a API do MAP não respondeu)': '(last valid version: the MAP API did not respond)',
    'Região': 'Region', 'Destino': 'Destination', 'Como chegar': 'How to get there', 'Para onde ir': 'Where to', 'Onde quer ir?': 'Where do you want to go?', 'Perto de mim': 'Near me', 'Veículos': 'Vehicles', 'Atualiza sozinho': 'Updates automatically',
    'Sem transbordos': 'No transfers', 'Clique no mapa para marcar o ponto de partida': 'Click the map to mark the starting point',
    'Está aqui': 'You are here', 'Ponto de partida': 'Starting point',
    // UC01
    'Escolha uma região': 'Choose a region',
    'O mapa mostra só o que fica nessa zona: as rotas e as paragens de todas as autoridades, com a próxima partida, e os temas do MAP.': 'The map shows only what is in that area: the routes and stops of every authority, with the next departure, and the MAP themes.',
    'Também pode procurar por destino ou partir da sua localização, nos separadores acima.': 'You can also search by destination or start from your location, in the tabs above.',
    'A carregar…': 'Loading…', 'Sem dados publicados': 'No published data', 'Sem dados publicados.': 'No published data.',
    'Esta região ainda não tem dados publicados.': 'This region has no published data yet.',
    'Sem horários publicados': 'No published timetables', 'Sem horários': 'No timetables', 'sem horários': 'no timetables',
    'Temas do MAP nesta região': 'MAP themes in this region', 'Paragens': 'Stops', 'Carregadores': 'Chargers', 'Estacionamento': 'Parking',
    'Sem licença': 'No licence', 'Licença': 'Licence',
    '⚠ Sem dados deste tema nesta região': '⚠ No data for this theme in this region', 'Sem dados deste tema nesta região': 'No data for this theme in this region',
    'Escolha uma paragem no mapa para ver os horários.': 'Choose a stop on the map to see the timetables.',
    'Ver veículos': 'Show vehicles', 'Esconder veículos': 'Hide vehicles', 'Paragem': 'Stop',
    'Dias úteis': 'Weekdays', 'Sábados': 'Saturdays', 'Domingos': 'Sundays',
    'Autocarros mais próximos': 'Nearest buses', 'Chega': 'Arrives', 'Autocarro': 'Bus', 'Posição': 'Position', 'a chegar': 'arriving', 'tempo real': 'live', 'planeado': 'planned', 'simulado': 'simulated',
    'Nenhum autocarro a caminho desta paragem neste momento. Mostram-se as próximas partidas do horário.': 'No bus is on its way to this stop right now. The scheduled next departures are shown.',
    'Próximas partidas': 'Next departures', 'Primeiras partidas': 'First departures', 'Linha': 'Line', 'Sentido': 'Direction', 'Horas': 'Times',
    'Ambos os sentidos': 'Both directions', 'Sem mais partidas hoje': 'No more departures today',
    'Sem horários publicados: mostram-se só as paragens e o itinerário dessa linha.': 'No published timetables: only the stops and the itinerary of that line are shown.',
    // UC01 A1/A2
    'Destino (paragem, localidade ou ponto de interesse)': 'Destination (stop, place or point of interest)', 'Procurar': 'Search',
    'Ex.: Hospital de Braga': 'E.g.: Hospital de Braga',
    'Experimente «Hospital de Braga», «Termas Romanas» ou «Câmara Municipal (Guimarães)». Pode procurar em qualquer das cinco regiões.': 'Try «Hospital de Braga», «Termas Romanas» or «Câmara Municipal (Guimarães)». You can search in any of the five regions.',
    'Não encontrámos esse destino. Escreva o nome de uma paragem, localidade ou ponto de interesse.': 'We could not find that destination. Type the name of a stop, place or point of interest.',
    'Não encontrámos esse destino.': 'We could not find that destination.',
    'Rotas que passam no destino': 'Routes that serve the destination', 'Só rotas diretas, sem transbordos.': 'Direct routes only, no transfers.',
    'Temas perto do destino': 'Themes near the destination', 'nenhum perto': 'none nearby',
    'Nenhuma rota passa neste destino.': 'No route serves this destination.', 'Estas são as paragens mais próximas com rotas.': 'These are the nearest stops with routes.',
    // UC03
    'Usar a sua localização?': 'Use your location?',
    'Para encontrar a paragem mais próxima de si, o GeoTransit precisa da localização do dispositivo.': 'To find the stop nearest to you, GeoTransit needs the device location.',
    'A localização só é usada nesta consulta e não fica guardada.': 'The location is only used for this search and is not stored.',
    'Autorizar': 'Allow', 'Recusar': 'Decline', 'Localização recusada.': 'Location declined.',
    'Clique no mapa para marcar de onde parte': 'Click the map to mark where you are starting from',
    ', ou use só o filtro por região e por destino.': ', or use only the region and destination filters.',
    'Usar só região e destino': 'Use only region and destination', 'Região da demonstração': 'Demo region',
    'Ponto de partida marcado no mapa.': 'Starting point marked on the map.', 'Para onde vai?': 'Where are you going?',
    // 15/12: textos novos do painel (melhor opção, avisos, folha do telemóvel)
    'A minha localização': 'My location', 'melhor opção': 'best option', 'às': 'at', '· sair até às': '· leave by',
    'Bilhete a bordo:': 'Ticket on board:', 'Preço do bilhete: consultar o operador': 'Ticket price: check with the operator',
    'Avisar-me deste autocarro': 'Notify me about this bus', 'Deixar de seguir': 'Stop following', 'Avisos deste autocarro': 'Alerts for this bus',
    'Avisar-me quando chegar à paragem': 'Notify me when it reaches the stop', 'Avisar-me do próximo autocarro da linha': 'Notify me of the next bus on the line',
    'Receba um aviso no telemóvel quando o autocarro se atrasar ou adiantar, quando passar a paragem anterior a': 'Get an alert on your phone when the bus is late or early, when it passes the stop before',
    ', quando estiver a chegar e quando chegar.': ', when it is arriving and when it arrives.',
    'Deixou de receber estes avisos.': 'You will no longer receive these alerts.',
    'Vai receber avisos deste autocarro: atraso, adiantado, quando passar a paragem anterior à sua, a chegar e quando chegar. O primeiro aviso já foi enviado.': 'You will get alerts for this bus: late, early, when it passes the stop before yours, when it is arriving and when it arrives. The first alert has already been sent.',
    'Ainda não vem nenhum a caminho: avisamos quando o próximo vier, se atrasar, quando passar a paragem anterior à sua e quando chegar. O primeiro aviso já foi enviado.': 'No bus is on its way yet: we will tell you when the next one comes, if it is late, when it passes the stop before yours and when it arrives. The first alert has already been sent.',
    'Todas as rotas': 'All routes', 'rotas': 'routes',
    'Pesquisar linha (número ou nome)…': 'Search line (number or name)…', 'Pesquisar linha': 'Search line', 'Mostrar ou esconder as rotas': 'Show or hide the routes', 'Origem': 'Origin',
    'Calculado a partir do horário': 'Calculated from the timetable', 'Enviado pelo gateway do operador': "Sent by the operator's gateway", 'Gateway de teste do protótipo': 'Prototype test gateway', 'Ver a linha no mapa': 'Show the line on the map',
    'Outros autocarros que passam no destino': 'Other buses that stop at the destination', 'Posição e atraso do gateway de teste (horário com atrasos simulados).': 'Position and delay from the test gateway (timetable with simulated delays).', 'Voltar': 'Back', 'Todos os veículos': 'All vehicles',
    'Destino. Ex.: Sé de Braga, Guimarães, Hospital…': 'Destination. E.g. Sé de Braga, Guimarães, Hospital…',
    'Subir o painel (ver mais informação)': 'Raise the panel (see more information)', 'Baixar o painel (mais mapa)': 'Lower the panel (more map)',
    'Créditos do mapa': 'Map credits', 'Gestão do Pentágono Urbano': 'Urban Pentagon management',
    'Entre aqui': 'Board here', 'sentido': 'towards', 'a pé': 'on foot', 'Próxima partida': 'Next departure', 'Pelo horário': 'Timetable', 'Em tempo real': 'Real time', 'Pelo horário:': 'Timetable:', 'Em tempo real:': 'Real time:', 'Ver o autocarro': 'Show the bus',
    'Não há rota direta daqui para o destino.': 'There is no direct route from here to the destination.',
    'O GeoTransit não calcula transbordos. Estas são as rotas que servem o destino.': 'GeoTransit does not calculate transfers. These are the routes that serve the destination.',
    'Nenhuma rota serve este destino.': 'No route serves this destination.',
    // UC02
    'Observado': 'Observed', 'Planeado': 'Planned', 'Simulado': 'Simulated', 'observado': 'observed', 'planeado': 'planned', 'simulado': 'simulated',
    'Planeado.': 'Planned.', 'planeados': 'planned', 'do horário': 'from timetable',
    '← Todos os veículos': '← All vehicles', 'Veículo escolhido': 'Selected vehicle', 'Próxima paragem': 'Next stop', 'Atraso': 'Delay', 'a horas': 'on time',
    'Tipo de dado': 'Data type', 'Última atualização': 'Last update', 'posição calculada a partir do horário': 'position calculated from the timetable',
    'Sem dados dinâmicos para este veículo: a posição vem do horário. É uma estimativa.': 'No live data for this vehicle: the position comes from the timetable. It is an estimate.',
    'O atraso só aparece quando há dados observados.': 'The delay only appears when there is observed data.',
    'Sem veículos em circulação.': 'No vehicles in service.', 'Mostram-se as rotas e a próxima partida.': 'The routes and the next departure are shown.',
    'Escolha um veículo no mapa ou na lista.': 'Choose a vehicle on the map or in the list.', 'De onde vem cada posição': 'Where each position comes from',
    'Há veículos': 'There are', ': sem dados dinâmicos ou com o fornecimento desatualizado, a posição vem do horário e está assinalada como tal.': ' vehicles: without live data or with an out-of-date supply, the position comes from the timetable and is marked as such.',
    // UC04
    'Ligar fonte de dados': 'Connect a data source', 'Fonte ativa': 'Source active',
    '1 · Fonte e dados': '1 · Source and details', '2 · Teste e amostra': '2 · Test and sample', '3 · Confirmar': '3 · Confirm', '4 · Ativo': '4 · Active',
    '1 · Fonte e dados ✓': '1 · Source and details ✓', '2 · Teste e amostra ✓': '2 · Test and sample ✓', '3 · Confirmar ✓': '3 · Confirm ✓',
    '1 · Que fonte quer ligar?': '1 · Which source do you want to connect?',
    'MAP: rotas, paragens, horários e temas de uma autoridade.': 'MAP: routes, stops, timetables and themes of an authority.',
    'Gateway: posição e estado dos veículos, enviados pelo operador.': 'Gateway: vehicle position and status, sent by the operator.',
    'Autoridade de transporte': 'Transport authority', 'Conjuntos de dados a importar': 'Datasets to import',
    'GTFS · rotas, paragens e horários': 'GTFS · routes, stops and timetables', 'Temas · carregadores e estacionamento': 'Themes · chargers and parking',
    'Endereço do gateway': 'Gateway address', 'Credencial': 'Credential', 'Ainda não é guardada nem usada neste protótipo.': 'Not stored or used in this prototype yet.',
    'GTFS direto': 'Direct GTFS', 'Nome da autoridade (ex.: Município de Braga)': 'Authority name (e.g. Município de Braga)', 'Endereço do ficheiro GTFS': 'GTFS file address', 'Resposta da fonte:': 'Source response:',
    'GTFS direto: horários de uma autoridade que ainda não estão no MAP, num ficheiro GTFS (.zip) com endereço https.': 'Direct GTFS: timetables of an authority that are not in the MAP yet, in a GTFS (.zip) file with an https address.',
    'Importa todos os conjuntos da autoridade (rotas, paragens, horários e temas), de 6 em 6 horas.': 'Imports all the datasets of the authority (routes, stops, timetables and themes), every 6 hours.',
    'Importa o ficheiro de 6 em 6 horas, com a mesma validação dos dados do MAP.': 'Imports the file every 6 hours, with the same validation as the MAP data.',
    'A partir de agora o sistema importa o ficheiro e valida-o, sem intervenção de ninguém, de 6 em 6 horas.': 'From now on the system imports the file and validates it, with no one stepping in, every 6 hours.',
    'Formato': 'Format', 'GTFS-Realtime (a confirmar)': 'GTFS-Realtime (to be confirmed)',
    'Gateway simulado (protótipo): os dados ficam com o tipo «simulado»': 'Simulated gateway (prototype): the data gets the «simulated» type',
    'Dica da demonstração: um endereço com «erro» simula uma fonte que não responde.': 'Demo tip: an address containing «erro» simulates a source that does not respond.',
    'Testar ligação →': 'Test connection →', 'A testar…': 'Testing…',
    'A fonte não respondeu ou recusou a ligação.': 'The source did not respond or refused the connection.',
    'Corrija os dados e teste outra vez.': 'Correct the details and test again.',
    'Conjuntos encontrados no MAP:': 'Datasets found in the MAP:', 'veículos ativos': 'active vehicles', 'viagens reconhecidas': 'recognised trips',
    '3 · Confirmar a ativação': '3 · Confirm activation', '← Corrigir dados': '← Correct details', 'Confirmar ativação': 'Confirm activation',
    'Estado: a atualizar': 'Status: updating',
    'A partir de agora o sistema importa ou recebe os dados, valida-os, marca o tipo de dado e vigia o fornecimento sem intervenção de ninguém. Se passarem 60 s sem dados válidos, marca-o como desatualizado e o mapa volta aos dados planeados.': 'From now on the system imports or receives the data, validates it, marks the data type and monitors the supply with no one stepping in. If 60 s pass without valid data, it marks the supply as out of date and the map falls back to planned data.',
    'Ver fornecimentos': 'View supplies', 'Ligar outra fonte': 'Connect another source', 'Fontes ligadas': 'Connected sources',
    'Ligar': 'Connect', 'Desligar': 'Disconnect', 'novo': 'new',
    'Ao desligar, a rede passa a mostrar só dados planeados, assinalados como tal.': 'When disconnected, the network shows only planned data, marked as such.',
    'Fornecimento desligado: a rede passa a dados planeados.': 'Supply disconnected: the network switches to planned data.',
    'Falta indicar a autoridade.': 'The authority is missing.',
    'O endereço tem de começar por https:// (as ligações usam HTTPS com TLS 1.2 ou superior).': 'The address must start with https:// (connections use HTTPS with TLS 1.2 or higher).',
    'A fonte não respondeu ao pedido de ligação (tempo esgotado ao fim de 10 s).': 'The source did not respond to the connection request (timed out after 10 s).',
    'A fonte recusou a ligação: falta a credencial.': 'The source refused the connection: the credential is missing.',
    'GTFS · rotas, paragens e horários (fictício)': 'GTFS · routes, stops and timetables (fictitious)', 'Tema · carregadores (fictício)': 'Theme · chargers (fictitious)',
    // UC05
    'Cada autoridade envia ao GeoTransit os horários (vindos do MAP) e as posições dos autocarros (vindas de um gateway). A cada um destes envios chamamos fornecimento.': 'Each authority sends GeoTransit its timetables (from the MAP) and its bus positions (from a gateway). Each of these is called a supply.',
    'Resposta da fonte:': 'Source response:', 'Conjuntos encontrados no MAP:': 'Datasets found in the MAP:', 'veículos ativos': 'active vehicles', 'viagens reconhecidas': 'recognised trips',
    'Há uma versão nova.': 'A new version is available.', 'Atualizar': 'Update', 'A atualizar…': 'Updating…',
    'Ocorrências': 'Occurrences', 'linhas com o mesmo problema': 'lines with the same problem', 'Valor': 'Value',
    'O servidor está a arrancar. Tente daqui a um minuto.': 'The server is starting. Try again in a minute.',
    'O serviço de avisos do telemóvel respondeu': 'The phone push service answered', 'Tente outra vez.': 'Try again.',
    'Os dados estão a chegar.': 'The data is arriving.', 'Ligado, mas sem dados novos há algum tempo.': 'Connected, but no new data for a while.',
    'Não conseguimos falar com a fonte.': 'We cannot reach the source.', 'Foi desligado. O mapa usa só os horários.': 'It was switched off. The map uses only the timetables.',
    'horários': 'timetables', 'posições': 'positions', 'O que quer dizer cada termo?': 'What does each term mean?',
    'Fornecimento': 'Supply', 'MAP': 'MAP', 'Gateway': 'Gateway', 'Novo teste de ligação': 'New connection test',
    'Os dados que uma autoridade envia ao GeoTransit: os horários, ou as posições dos autocarros.': 'The data an authority sends to GeoTransit: the timetables, or the bus positions.',
    'O portal de dados do Pentágono Urbano (Minho Access Point). É de lá que vêm os horários, as linhas e as paragens.': 'The Urban Pentagon data portal (Minho Access Point). The timetables, lines and stops come from there.',
    'A ligação de um operador que envia, em tempo real, onde estão os autocarros.': 'An operator connection that sends, in real time, where the buses are.',
    'Quando chegaram os últimos dados válidos.': 'When the last valid data arrived.',
    'Até quando valem os horários publicados. Aparece ⚠ quando faltam 15 dias ou menos.': 'Until when the published timetables are valid. ⚠ appears when 15 days or fewer remain.',
    'O motivo da última falha e, quando há, o ficheiro, a linha e o campo onde está o problema.': 'The reason for the last failure and, when known, the file, line and field with the problem.',
    'Tenta falar outra vez com a fonte, agora, e diz se respondeu.': 'Tries to reach the source again, now, and says whether it answered.',
    'Tenta falar outra vez com a fonte e diz se respondeu.': 'Tries to reach the source again and says whether it answered.',
    'O que correu mal da última vez que os dados chegaram.': 'What went wrong the last time data arrived.',
    'Estão os dados a chegar?': 'Is the data arriving?', 'Autoridade': 'Authority', 'Todas as autoridades': 'All authorities',
    'a atualizar': 'updating', 'desatualizado': 'out of date', 'sem ligação': 'no connection', 'desligado': 'disconnected',
    'A atualizar': 'Updating', 'Desatualizado': 'Out of date', 'Sem ligação': 'No connection', 'Desligado': 'Disconnected',
    'Fornecimento': 'Supply', 'Estado': 'Status', 'Validade dos horários': 'Timetable validity', 'SIMULADO': 'SIMULATED', 'agora': 'now',
    'O sistema apenas regista. As sanções aos operadores cabem à autoridade.': 'The system only records. Penalties for operators are up to the authority.',
    'Fornecimentos com problemas': 'Supplies with problems',
    'Filtre pela autoridade e escolha um fornecimento na tabela para ver o último erro.': 'Filter by authority and choose a supply in the table to see the last error.',
    'Último erro': 'Last error', 'Quando': 'When', 'Ficheiro': 'File', 'Campo': 'Field', 'Motivo': 'Reason',
    'Ligado, mas sem dados válidos há mais de 60 s.': 'Connected, but no valid data for more than 60 s.', 'Sem erros registados.': 'No errors recorded.',
    'Pedir novo teste de ligação': 'Request a new connection test', '← Todos': '← All',
    'Teste da vigilância (FUN-06)': 'Monitoring test (FUN-06)',
    'Pare o envio do gateway simulado: ao fim de 60 s fica «desatualizado» e os veículos simulados passam a planeados no mapa.': 'Stop the simulated gateway from sending: after 60 s it becomes «out of date» and the simulated vehicles turn into planned ones on the map.',
    'Parar envio': 'Stop sending', 'Retomar envio': 'Resume sending',
    'Paragem sem coordenadas. O dado foi posto de lado e não aparece no mapa.': 'Stop without coordinates. The record was set aside and does not appear on the map.',
    'A API do MAP não respondeu ao pedido de importação. Esta autoridade ainda não tem dados publicados.': 'The MAP API did not respond to the import request. This authority has no published data yet.',
    'A fonte continua sem responder.': 'The source still does not respond.', 'A fonte respondeu ao teste.': 'The source responded to the test.',
    // UC06
    'Abrir pedido': 'Open a request', 'Pedido registado': 'Request registered', 'Número do pedido': 'Request number',
    'Guarde este número. A resposta chega ao email que indicou.': 'Keep this number. The reply will be sent to the email you gave.',
    'Voltar à ajuda': 'Back to help', 'Modelo': 'Template', 'Reportar um problema': 'Report a problem', 'Pedir ajuda sobre um tópico': 'Ask for help on a topic',
    'O que aconteceu *': 'What happened *', 'Sobre que tópico precisa de ajuda *': 'Which topic do you need help with *',
    'Nome (opcional)': 'Name (optional)', 'Email de contacto (obrigatório sem conta) *': 'Contact email (required without an account) *',
    'Enviar pedido': 'Send request', 'Depois de enviar, recebe o número do pedido.': 'After sending, you get the request number.',
    'descrição': 'description', 'email de contacto': 'contact email',
    // atributos (aria-label, title, placeholder)
    'GeoTransit, início': 'GeoTransit, home', 'Secções': 'Sections', 'Todos os dados desta versão são inventados': 'All data in this version is made up', 'Língua': 'Language',
    'Símbolo do Pentágono Urbano, com uma cidade em cada vértice': 'Urban Pentagon symbol, with a city at each vertex', 'Mapa esquemático da rede': 'Schematic network map',
    'Tipo de mapa': 'Map type', 'Controlos do mapa': 'Map controls', 'Aproximar': 'Zoom in', 'Afastar': 'Zoom out', 'Ver toda a região': 'Fit the whole region',
    'Centrar na minha localização': 'Centre on my location', 'Aqui perto': 'Nearby', 'Perto de si': 'Near you', 'Perto de si: temas próximos de si': 'Near you: themes near you', 'Temas próximos de si': 'Themes near you', 'Aqui perto: temas próximos de si': 'Nearby: themes near you', 'Onde estou (centrar o mapa em mim)': 'Where am I (centre the map on me)', 'Modo de pesquisa': 'Search mode', 'Dia': 'Day', 'Passos do assistente': 'Wizard steps',
    'Outra autoridade': 'Other authority', 'Esconder linhas': 'Hide lines', 'Mostrar linhas': 'Show lines', 'Fechar a barra lateral': 'Close the side panel', 'Abrir a barra lateral': 'Open the side panel', 'Regiões': 'Regions', 'próxima partida': 'next departure',
    // Destino com origem: melhor opção, entrada e saída, sugestões e escolher no mapa
    'até à paragem': 'to the stop', 'Apanhar a': 'Take', 'Sair em': 'Get off at', 'até ao destino': 'to the destination', 'próxima às': 'next at', 'sem mais partidas hoje': 'no more departures today',
    'Clique no mapa no sítio para onde quer ir.': 'Click the map where you want to go.', 'Clique no mapa para marcar o destino…': 'Click the map to mark the destination…', 'Selecionar o destino no mapa': 'Pick the destination on the map',
    'Não foi possível obter a morada desse ponto.': 'Could not get the address of that point.',
    'Monumento': 'Monument', 'Cultura': 'Culture', 'Saúde': 'Health', 'Ensino': 'Education', 'Centro da cidade': 'City centre', 'Parque': 'Park',
  };
  const R = [   // padrões com valores
    [/^Melhor opção a partir de (.+)$/, (m, a) => 'Best option from ' + t(a)], [/^De autocarro a partir de (.+)$/, (m, a) => 'By bus from ' + t(a)], [/^Chega a (.+)$/, (m, a) => 'Arrives at ' + a], [/^(\d\d:\d\d) em (.+)$/, (m, a, b) => a + ' at ' + b], [/^chega às (\d\d:\d\d) \(~(\d+) min\)$/, (m, a, b) => `arrives at ${a} (~${b} min)`], [/^\(horário (\d\d:\d\d), ([+−]\d+ min)\)$/, (m, a, b) => `(timetable ${a}, ${b})`], [/^horário (\d\d:\d\d) · ([+−]\d+ min)$/, (m, a, b) => `timetable ${a} · ${b}`], [/^parte às (\d\d:\d\d)\.$/, (m, a) => `departs at ${a}.`], [/^ainda nenhum autocarro desta linha vem a caminho de (.+) \(até 60 min\)\.$/, (m, a) => `no bus on this line is on its way to ${a} yet (within 60 min).`], [/^Ainda não há nenhum autocarro desta linha a caminho de (.+)\.$/, (m, a) => 'No bus on this line is on its way to ' + a + ' yet.'], [/^Próxima partida às (.+)\.$/, (m, a) => 'Next departure at ' + a + '.'], [/^~(\d+) min a pé$/, (m, a) => `~${a} min on foot`],
    [/^De autocarro demora ~(\d+) min, contando com a espera: não poupa pelo menos 3 min\.$/, (m, a) => `By bus it takes ~${a} min, including the wait: it does not save at least 3 min.`],
    [/^\(~(\d+) min\) até à paragem$/, (m, a) => `(~${a} min) to the stop`], [/^\(~(\d+) min\) até ao destino$/, (m, a) => `(~${a} min) to the destination`],
    [/^· ~(\d+) min de autocarro$/, (m, a) => `· ~${a} min by bus`], [/^Tempo de viagem: ~(\d+) min$/, (m, a) => `Travel time: ~${a} min`],
    [/^· chegada ao destino ~(.+)$/, (m, a) => '· arrival at the destination ~' + a], [/^Outros horários: (.+)$/, (m, a) => 'Other times: ' + a],
    [/^GTFS Município de (.+)$/, (m, a) => 'GTFS ' + a + ' Municipality'], [/^Ver outras rotas que passam no destino · (\d+)$/, (m, a) => 'See other routes that stop at the destination · ' + a], [/^Ver outras rotas a partir de (.+) · (\d+)$/, (m, a, n) => 'See other routes from ' + t(a) + ' · ' + n],
    [/^a (\d+) m$/, (m, a) => a + ' m away'], [/^(\d+) min · (\d+) m$/, (m, a, b) => a + ' min · ' + b + ' m'],
    [/^(\d+) m a pé$/, (m, a) => a + ' m on foot'], [/^(\d+,?\d*) km a pé$/, (m, a) => a + ' km on foot'], [/^\(chega às (.+)\)$/, (m, a) => `(arrives at ${a})`],
    [/^a (.+) da origem$/, (m, a) => a + ' from the origin'], [/^sair em (.+)$/, (m, a) => 'get off at ' + a],
    [/^Entrada: (.+)$/, (m, a) => 'Boarding: ' + a], [/^Saída: (.+)$/, (m, a) => 'Get off: ' + a],
    [/^Dados do MAP importados em (.+?)(?: · válidos até (.+))?$/, (m, a, b) => 'MAP data imported on ' + a + (b ? ' · valid until ' + b : '')],
    [/^Os horários publicados no MAP são válidos até (.+)\.$/, (m, a) => `The timetables published in the MAP are valid until ${a}.`],
    [/^Nenhuma linha desta paragem tem horários válidos para (\S+)\.(?: Os horários publicados no MAP são válidos até (.+)\.)?$/, (m, a, b) => `No line at this stop has valid timetables for ${a}.` + (b ? ` The timetables published in the MAP are valid until ${b}.` : '')],
    [/^Linha (.+) escolhida: só as paragens dela e os carregadores e o estacionamento a menos de 300 m\.$/, (m, a) => `Line ${a} selected: only its stops, and chargers and parking within 300 m.`],
    [/^O MAP respondeu com o código (\d+)\.$/, (m, a) => `The MAP answered with code ${a}.`], [/^A fonte respondeu com o código (\d+)\.$/, (m, a) => `The source answered with code ${a}.`],
    [/^A fonte não respondeu ao pedido de ligação \((.+)\)\.$/, (m, a) => `The source did not answer the connection request (${a}).`],
    [/^Região: (.+)$/, (m, a) => 'Region: ' + a], [/^Tema: (.+)$/, (m, a) => 'Theme: ' + t(a)], [/^Paragem: (.+)$/, (m, a) => 'Stop: ' + a], [/^Destino: (.+)$/, (m, a) => 'Destination: ' + a],
    [/^Rotas de (.+)$/, (m, a) => 'Routes in ' + a], [/^(\d+) rotas$/, (m, a) => a + ' routes'], [/^← Paragens de (.+)$/, (m, a) => '← Stops in ' + a], [/^Paragens de (.+)$/, (m, a) => 'Stops in ' + a],
    [/^licença:? (.+)$/, (m, a) => 'licence: ' + t(a)], [/^paragem (.+)$/, (m, a) => 'stop ' + a], [/^sentido (.+)$/, (m, a) => 'towards ' + a],
    [/^importação do MAP de (\S+ \S+|\S+)(.*)$/, (m, a, b) => 'MAP import of ' + a + (b.trim() ? ' ' + t(b.trim()) : '')],
    [/^Fonte: (.+), dados importados do MAP$/, (m, a) => 'Source: ' + t(a) + ', data imported from the MAP'],
    [/^(-?\d+) min \(adiantado\)$/, (m, a) => a + ' min (early)'],
    [/^\((\d+)\) · enviado pelo gateway do operador\.$/, (m, a) => `(${a}) · sent by the operator's gateway.`],
    [/^\((\d+)\) · calculado a partir do horário\.$/, (m, a) => `(${a}) · calculated from the timetable.`],
    [/^\((\d+)\) · gateway de teste do protótipo\.$/, (m, a) => `(${a}) · prototype test gateway.`],
    [/^(\d+) perto$/, (m, a) => a + ' nearby'], [/^(\d+) m do destino$/, (m, a) => a + ' m from the destination'], [/^(\d+) m$/, m => m],
    [/^Posição de demonstração \(centro de (.+)\)\.$/, (m, a) => `Demo position (centre of ${a}).`],
    [/^Rota direta\. A paragem fica antes do destino \((.+)\) e no sentido da rota\.$/, (m, a) => `Direct route. The stop is before the destination (${a}) and in the route's direction.`],
    [/^Ligação de teste resultou$/, () => 'Test connection succeeded'],
    [/^Depois de ativado, o fornecimento fica no estado «a atualizar» e o sistema (importa os dados periodicamente|recebe as posições), valida-os e vigia o fornecimento sozinho\.$/,
      (m, a) => `Once activated, the supply goes to the «updating» status and the system ${a.startsWith('importa') ? 'imports the data periodically' : 'receives the positions'}, validates it and monitors the supply on its own.`],
    [/^(MAP|Gateway simulado|Gateway) de (.+) ativado$/, (m, a, b) => `${t(a)} for ${t(b)} activated`],
    [/^há (\d+) s$/, (m, a) => a + ' s ago'], [/^acaba em ≤ (\d+) dias$/, (m, a) => `ends in ≤ ${a} days`],
    [/^Envio parado há (\d+) s\.$/, (m, a) => `Sending stopped ${a} s ago.`],
    [/^A API do MAP não respondeu ao pedido de importação\. O mapa continua com a última versão válida \((.+)\)\. Nova tentativa automática dentro de (\d+) min\.$/,
      (m, a, b) => `The MAP API did not respond to the import request. The map keeps the last valid version (${a}). Automatic retry in ${b} min.`],
    [/^(.+) Corrija os dados e teste outra vez\.$/, (m, a) => t(a) + ' Correct the details and test again.'],
    [/^Faltam campos obrigatórios: (.+)\. O pedido não foi enviado\.$/, (m, a) => `Required fields missing: ${a.split(', ').map(t).join(', ')}. The request was not sent.`],
    [/^Veículo da linha (.+), (\w+)$/, (m, a, b) => `Line ${a} vehicle, ${t(b)}`],
    [/^Município de (.+) \(fictício\)$/, (m, a) => a + ' Municipality (fictitious)'], [/^Município de (.+)$/, (m, a) => a + ' Municipality'],
    [/^(.+) \((fictícia|fictício|fictícios|fictícias)\)$/, (m, a) => t(a) + ' (fictitious)'],
    [/^Gateway simulado$/, () => 'Simulated gateway'], [/^Gateway simulado \(ambiente de teste\)$/, () => 'Simulated gateway (test environment)'],
    [/^⚠ (.+): sem dados deste tema nesta região$/, (m, a) => `⚠ ${t(a)}: no data for this theme in this region`], [/^⚠ (.+)$/, (m, a) => '⚠ ' + t(a)], [/^· (.+)$/, (m, a) => '· ' + t(a)], [/^(.+) ·$/, (m, a) => t(a) + ' ·'],
  ];
  function t(s) {                          // traduz um texto (sem espaços nas pontas)
    if (X[s] != null) return X[s];
    for (const [re, f] of R) { const m = s.match(re); if (m) return f(...m); }
    if (s.includes(' · ')) { const p = s.split(' · '); if (p.length > 1) { const q = p.map(x => t(x)); if (q.some((x, i) => x !== p[i])) return q.join(' · '); } }
    return s;
  }
  function tx(raw) { const m = raw.match(/^(\s*)([\s\S]*?)(\s*)$/); if (!m[2]) return raw; const o = t(m[2]); return o === m[2] ? raw : m[1] + o + m[3]; }

  let lang = 'pt';
  const origText = new WeakMap(), origAttr = new WeakMap(), touched = new Set();
  const ATTRS = ['aria-label', 'title', 'placeholder'];
  const skip = el => !el || el.closest('textarea,script,style,code,.leaflet-tile-pane');
  function doText(n) {
    if (skip(n.parentElement)) return;
    const cur = n.nodeValue; const o = tx(cur); if (o === cur) return;
    origText.set(n, cur); touched.add(n); n.nodeValue = o;
  }
  function doEl(el) {
    if (skip(el)) return;
    for (const a of ATTRS) { const v = el.getAttribute(a); if (!v) continue; const o = tx(v); if (o === v) continue;
      const m = origAttr.get(el) || {}; if (!(a in m)) m[a] = v; origAttr.set(el, m); touched.add(el); el.setAttribute(a, o); }
  }
  function walk(root) {
    if (root.nodeType === 3) return doText(root);
    if (root.nodeType !== 1) return;
    doEl(root); root.querySelectorAll('[aria-label],[title],[placeholder]').forEach(doEl);
    const w = document.createTreeWalker(root, NodeFilter.SHOW_TEXT); let n; while ((n = w.nextNode())) doText(n);
  }
  const obs = new MutationObserver(ms => {
    if (lang !== 'en') return;
    for (const m of ms) {
      if (m.type === 'childList') m.addedNodes.forEach(walk);
      else if (m.type === 'characterData') doText(m.target);
      else if (m.type === 'attributes') doEl(m.target);
    }
  });
  function set(l) {
    lang = l;
    if (l === 'en') { walk(document.body); document.title = 'GeoTransit · Urban Pentagon' + (window.GT && GT.real ? '' : ' (demo)');
      obs.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ATTRS }); }
    else {
      obs.disconnect();
      touched.forEach(n => { if (n.nodeType === 3) { if (origText.has(n)) n.nodeValue = origText.get(n); } else { const m = origAttr.get(n) || {}; for (const a in m) n.setAttribute(a, m[a]); origAttr.delete(n); } });
      touched.clear(); document.title = 'GeoTransit · Pentágono Urbano' + (window.GT && GT.real ? '' : ' (demonstração)');
    }
  }
  window.GTi18n = { set, t };
})();
