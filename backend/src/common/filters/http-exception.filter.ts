import {
  Catch,
  HttpException,
  HttpStatus,
  Inject,
  Logger,
  type ArgumentsHost,
  type ExceptionFilter,
} from '@nestjs/common';
import { HttpAdapterHost } from '@nestjs/core';
import { STATUS_CODES } from 'node:http';

interface ErrorResponse {
  message?: string | string[];
  details?: unknown;
}

@Catch()
export class HttpExceptionFilter implements ExceptionFilter {
  private readonly logger = new Logger(HttpExceptionFilter.name);

  constructor(
    @Inject(HttpAdapterHost) private readonly adapterHost: HttpAdapterHost,
  ) {}

  catch(exception: unknown, host: ArgumentsHost): void {
    const { httpAdapter } = this.adapterHost;
    const response = host.switchToHttp().getResponse();
    if (httpAdapter.isHeadersSent(response)) {
      httpAdapter.end(response);
      return;
    }

    const httpException = exception instanceof HttpException ? exception : null;
    const statusCode =
      httpException?.getStatus() ?? HttpStatus.INTERNAL_SERVER_ERROR;
    const error = STATUS_CODES[statusCode] ?? 'HTTP Error';

    if (statusCode >= 500) {
      this.logger.error(exception);
      httpAdapter.reply(
        response,
        { statusCode, error, message: error },
        statusCode,
      );
      return;
    }

    const payload = httpException?.getResponse() ?? {};
    const body: ErrorResponse =
      typeof payload === 'string' ? { message: payload } : payload;
    const message = Array.isArray(body.message)
      ? body.message.join('; ')
      : body.message;
    httpAdapter.reply(
      response,
      {
        statusCode,
        error,
        message: typeof message === 'string' && message ? message : error,
        details: body.details,
      },
      statusCode,
    );
  }
}
