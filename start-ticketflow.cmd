@echo off
setlocal
cd /d "%~dp0"

for /f "usebackq tokens=1,* delims==" %%A in (".env") do if not "%%A"=="" if not "%%A:~0,1"=="#" set "%%A=%%B"

echo Starting TicketFlow infrastructure...
docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
if errorlevel 1 (
  echo Docker startup failed. Check Docker Desktop and the .env file.
  pause
  exit /b 1
)

echo Installing the shared security module...
call mvn -pl security-common -am install -DskipTests
if errorlevel 1 (
  echo Maven could not install security-common.
  pause
  exit /b 1
)

set "CONFIG_GIT_URI=https://github.com/aymenyassine/ticketflow-config.git"
set "CUSTOMER_DB_PASSWORD=ticketflow"

call :start_service 8888 "Config Server" "services/conf-server"
call :wait_port 8888 "Config Server"
if errorlevel 1 exit /b 1

call :start_service 8761 "Eureka" "services/Discovery-server"
call :wait_port 8761 "Eureka"
if errorlevel 1 exit /b 1

call :start_service 8081 "Customer Service" "services/customer-service"
call :start_service 8083 "Event Service" "services/event-service"
call :start_service 8084 "Booking Service" "services/booking-service"
call :start_service 8085 "Payment Service" "services/payment-service"
call :start_service 8089 "AI Assistant Service" "services/ai-assistant-service"
call :start_service 8080 "API Gateway" "services/gateway-server"

echo.
echo TicketFlow startup commands were launched.
echo Eureka dashboard: http://localhost:8761
echo Public event catalogue: http://localhost:8080/event-service/api/v1/events
echo Keep the opened service windows running.
pause
exit /b 0

:start_service
powershell -NoProfile -Command "if (Test-NetConnection -ComputerName localhost -Port %~1 -InformationLevel Quiet) { exit 1 } else { exit 0 }"
if not errorlevel 1 (
  echo Starting %~2...
  start "%~2" /D "%~dp0" cmd /k "set ""CONFIG_GIT_URI=%CONFIG_GIT_URI%"" && set ""CUSTOMER_DB_PASSWORD=%CUSTOMER_DB_PASSWORD%"" && set ""TELEGRAM_BOT_TOKEN=%TELEGRAM_BOT_TOKEN%"" && set ""TELEGRAM_WEBHOOK_SECRET=%TELEGRAM_WEBHOOK_SECRET%"" && set ""TELEGRAM_SEND_REPLIES=%TELEGRAM_SEND_REPLIES%"" && mvn -pl %~3 spring-boot:run"
) else (
  echo %~2 already appears to be running on port %~1. Skipping it.
)
exit /b 0

:wait_port
echo Waiting for %~2 on port %~1...
powershell -NoProfile -Command "$port=%~1; $limit=(Get-Date).AddMinutes(2); while ((Get-Date) -lt $limit) { if (Test-NetConnection -ComputerName localhost -Port $port -InformationLevel Quiet) { exit 0 }; Start-Sleep -Seconds 2 }; exit 1"
if errorlevel 1 (
  echo %~2 did not start on port %~1. Check its service window.
  pause
  exit /b 1
)
exit /b 0
