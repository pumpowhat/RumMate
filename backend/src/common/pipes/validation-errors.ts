import { BadRequestException } from '@nestjs/common';
import type { ValidationError } from 'class-validator';

interface FieldError {
  field: string;
  message: string;
}

function fieldErrors(errors: ValidationError[], parent = ''): FieldError[] {
  return errors.flatMap((error) => {
    const field = parent ? `${parent}.${error.property}` : error.property;
    return [
      ...Object.values(error.constraints ?? {}).map((message) => ({
        field,
        message,
      })),
      ...fieldErrors(error.children ?? [], field),
    ];
  });
}

export function validationException(errors: ValidationError[]) {
  return new BadRequestException({
    message: 'Validation failed',
    details: fieldErrors(errors),
  });
}
