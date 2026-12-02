# Portfolio Value-at-Risk Analysis application

The application is a Maven Java project that accepts a portfolio submission via an REST endpoint.  It will load (via Massive API)
the historical chart data for all of the given (currently stock symbols only) and run three VAR analysis methods:

- Parametric (Covariance/Variance)
- Historical Backtesting (P&L at 95% confidence level)
- Monte Carlo Simulation (at 90%, 95%, 99%, 99.9% confidence levels)

The response contains summary data plus the Monte Carlo trial matrix data.

## Java REST Service

### GET /api/analysis
This endpoint will run a preset demo portfolio and return the return the results as JSON

### POST /api/analysis
This endpoint will accept a JSON payload containing symbols, values, weights and quantities of a securities portfolio.

